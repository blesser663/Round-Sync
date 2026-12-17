package ca.pkay.rcloneexplorer.activities

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Activities.SharingActivity
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SharingActivityPreflightTest {
    private val application: RoundSyncApplication
        get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = application
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private var rcloneInstallation: TestRcloneInstallation? = null

    @Before
    fun setUp() {
        configFile.delete()
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
        ShadowDialog.reset()
        ShadowContentResolver.reset()
        rcloneInstallation = null
        try {
            WorkManager.initialize(
                context,
                Configuration.Builder().setExecutor { it.run() }.build(),
            )
        } catch (e: IllegalStateException) {
            Log.d("SharingActivityPreflightTest", "WorkManager already initialized", e)
        }
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        configFile.delete()
        ShadowDialog.reset()
        ShadowContentResolver.reset()
        SharedUploadStaging.root(context)?.deleteRecursively()
    }

    private fun installRclone(executor: ProcessExecutor) {
        val rclone = Rclone(context, executor)
        rcloneInstallation = installTestRclone(application, rclone)
        configFile.writeText("[drive]\ntype = local\n")
    }

    private fun sendIntent(): Intent =
        Intent(context, SharingActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("content://share/preflight.txt"))
        }

    private fun readyState(): Bundle =
        Bundle().apply {
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = true,
                ),
            )
        }

    private fun pendingUploadState(): Bundle =
        Bundle().apply {
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = true,
                    pendingRemote = RemoteItem("drive", "local"),
                    pendingTargetPath = "/folder",
                ),
            )
        }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitCondition(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            idleMain()
            check(System.nanoTime() < deadline) { "Timed out waiting for condition" }
            Thread.sleep(5)
        }
        idleMain()
    }

    private fun dialogTexts(dialog: Dialog): List<String> {
        val root = dialog.window?.decorView ?: return emptyList()

        fun collect(view: View): List<String> =
            when (view) {
                is TextView -> {
                    listOfNotNull(view.text?.toString())
                }

                is ViewGroup -> {
                    (0 until view.childCount).flatMap { index ->
                        collect(view.getChildAt(index))
                    }
                }

                else -> {
                    emptyList()
                }
            }
        return collect(root)
    }

    @Test(timeout = 15_000)
    fun slowCatalogDoesNotBlockOnCreateAndShowsLoadingFeedback() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        val ranOnMainThread = AtomicBoolean(false)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    if (Looper.getMainLooper().thread === Thread.currentThread()) {
                        ranOnMainThread.set(true)
                    }
                    dumpStarted.countDown()
                    TestProcess(
                        outputText = """{"drive":{"type":"local"}}""",
                        onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                    )
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(readyState())
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue("Catalog dump should start off main", dumpStarted.await(5, TimeUnit.SECONDS))
            assertFalse("Catalog dump must not run on main thread", ranOnMainThread.get())
            assertFalse(activity.isFinishing)
            assertEquals(
                View.VISIBLE,
                activity.findViewById<View>(R.id.sharing_loading).visibility,
            )
            assertNull(activity.supportFragmentManager.findFragmentById(R.id.flFragment))

            releaseDump.countDown()
            awaitCondition {
                activity.findViewById<View>(R.id.sharing_loading).visibility == View.GONE &&
                    activity.supportFragmentManager.findFragmentById(R.id.flFragment) != null
            }
            assertFalse(activity.isFinishing)
        } finally {
            releaseDump.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test(timeout = 15_000)
    fun catalogFailureShowsRetryableFailureAndRetryRecovers() {
        val dumpCalls = AtomicInteger(0)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    if (dumpCalls.incrementAndGet() == 1) {
                        TestProcess(outputText = "not json")
                    } else {
                        TestProcess(outputText = """{"drive":{"type":"local"}}""")
                    }
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(readyState())
                .start()
                .resume()
        val activity = controller.get()
        try {
            awaitCondition { ShadowDialog.getLatestDialog() != null }
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val texts = dialogTexts(dialog)
            assertTrue(
                "Failure dialog should report remote fetch failure, was $texts",
                texts.any { it == context.getString(R.string.error_getting_remotes) },
            )
            assertTrue(
                "Failure dialog should explain configuration failure, was $texts",
                texts.any { it == context.getString(R.string.error_getting_config) },
            )
            assertFalse(activity.isFinishing)
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.sharing_loading).visibility,
            )

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            awaitCondition {
                activity.supportFragmentManager.findFragmentById(R.id.flFragment) != null &&
                    activity.findViewById<View>(R.id.sharing_loading).visibility == View.GONE
            }
            assertEquals(2, dumpCalls.get())
            assertFalse(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test(timeout = 15_000)
    fun rotationWhileCatalogLoadsCancelsOldProcessAndStartsFreshActivity() {
        val firstDumpStarted = CountDownLatch(1)
        val dumpCalls = AtomicInteger(0)
        val slowChild = ProcessBuilder("sleep", "30").start()
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    if (dumpCalls.incrementAndGet() == 1) {
                        firstDumpStarted.countDown()
                        slowChild
                    } else {
                        TestProcess(outputText = """{"drive":{"type":"local"}}""")
                    }
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val firstController =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(readyState())
        val firstActivity = firstController.get()
        var firstDestroyed = false
        var secondController: org.robolectric.android.controller.ActivityController<SharingActivity>? = null
        try {
            assertTrue(firstDumpStarted.await(5, TimeUnit.SECONDS))
            assertEquals(
                View.VISIBLE,
                firstActivity.findViewById<View>(R.id.sharing_loading).visibility,
            )
            val savedState = Bundle()
            firstController.saveInstanceState(savedState)

            firstController.pause().stop().destroy()
            firstDestroyed = true
            assertTrue(
                "Destroying the old activity must cancel and destroy its catalog process",
                slowChild.waitFor(3, TimeUnit.SECONDS),
            )

            secondController =
                Robolectric
                    .buildActivity(SharingActivity::class.java, sendIntent())
                    .create(savedState)
                    .start()
                    .resume()
            val secondActivity = secondController.get()
            awaitCondition {
                secondActivity.supportFragmentManager.findFragmentById(R.id.flFragment) != null &&
                    secondActivity.findViewById<View>(R.id.sharing_loading).visibility == View.GONE
            }
            assertEquals(2, dumpCalls.get())
            assertFalse(secondActivity.isFinishing)
            assertNull(ShadowDialog.getLatestDialog())
        } finally {
            slowChild.destroy()
            secondController?.pause()?.stop()?.destroy()
            if (!firstDestroyed) firstController.pause().stop().destroy()
        }
    }

    @Test(timeout = 15_000)
    fun destroyingActivityDuringSlowCatalogIgnoresResultAndShowsNothing() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    dumpStarted.countDown()
                    TestProcess(
                        outputText = """{"drive":{"type":"local"}}""",
                        onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                    )
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(readyState())
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue(dumpStarted.await(5, TimeUnit.SECONDS))
            controller.pause().stop().destroy()
            releaseDump.countDown()
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertTrue(activity.isDestroyed)
            assertNull(ShadowDialog.getLatestDialog())
            assertNull(activity.supportFragmentManager.findFragmentById(R.id.flFragment))
        } finally {
            releaseDump.countDown()
            if (!activity.isDestroyed) {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test(timeout = 15_000)
    fun preflightFailureWhileStoppedDefersDialogUntilStarted() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    dumpStarted.countDown()
                    TestProcess(
                        outputText = "not json",
                        onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                    )
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(readyState())
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue(dumpStarted.await(5, TimeUnit.SECONDS))
            controller.pause().stop()
            releaseDump.countDown()
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertNull(ShadowDialog.getLatestDialog())
            assertFalse(activity.isFinishing)

            controller.start().resume()
            awaitCondition { ShadowDialog.getLatestDialog() != null }
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val texts = dialogTexts(dialog)
            assertTrue(
                "Failure dialog should report remote fetch failure, was $texts",
                texts.any { it == context.getString(R.string.error_getting_remotes) },
            )
            assertFalse(activity.isFinishing)
        } finally {
            releaseDump.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test(timeout = 15_000)
    fun preflightReadyWhileStoppedDefersPendingUploadUntilStarted() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    dumpStarted.countDown()
                    TestProcess(
                        outputText = """{"drive":{"type":"local"}}""",
                        onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                    )
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(pendingUploadState())
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue(dumpStarted.await(5, TimeUnit.SECONDS))
            controller.pause().stop()
            releaseDump.countDown()
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertFalse(activity.isFinishing)
            assertNull(ShadowDialog.getLatestDialog())
            val waitingState = Bundle()
            controller.saveInstanceState(waitingState)
            assertTrue(SharingUploadStateStore.restore(waitingState).hasPendingUpload)

            controller.start().resume()
            awaitCondition { activity.isFinishing }
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
        } finally {
            releaseDump.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test(timeout = 15_000)
    fun restoredPreflightReadyPendingUploadWaitsForStartedBeforeQueueing() {
        installRclone(
            ProcessExecutor { _, _ ->
                TestProcess(outputText = """{"drive":{"type":"local"}}""")
            },
        )
        val savedState =
            pendingUploadState().apply {
                putBoolean("ca.pkay.rcexplorer.SharingActivity.PREFLIGHT_READY", true)
            }
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent())
                .create(savedState)
        val activity = controller.get()
        try {
            idleMain()
            Thread.sleep(50)
            idleMain()
            assertFalse(activity.isFinishing)
            assertNull(ShadowDialog.getLatestDialog())
            val waitingState = Bundle()
            controller.saveInstanceState(waitingState)
            assertTrue(SharingUploadStateStore.restore(waitingState).hasPendingUpload)

            controller.start().resume()
            awaitCondition { activity.isFinishing }
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
