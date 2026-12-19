@file:Suppress("LargeClass")

package ca.pkay.rcloneexplorer.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.view.View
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
import ca.pkay.rcloneexplorer.sharing.ShareFailure
import ca.pkay.rcloneexplorer.sharing.SharingStatusStateStore
import ca.pkay.rcloneexplorer.sharing.SharingStatusTags
import ca.pkay.rcloneexplorer.sharing.awaitStatusText
import ca.pkay.rcloneexplorer.sharing.clickStatusAction
import ca.pkay.rcloneexplorer.sharing.statusNode
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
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
import java.io.InputStream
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
        resetComposeMainDispatcher()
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

    private fun sendIntent(uri: Uri = Uri.parse("content://share/preflight.txt")): Intent =
        Intent(context, SharingActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
        }

    private fun blockingShareStream(
        content: String,
        entered: CountDownLatch,
        release: CountDownLatch,
    ): InputStream =
        object : InputStream() {
            private val bytes = content.toByteArray()
            private var index = 0
            private var released = false

            override fun read(): Int {
                if (!released) {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    released = true
                }
                return if (index < bytes.size) bytes[index++].toInt() and 0xFF else -1
            }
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

    private fun pendingUploadState(): Bundle {
        val staged =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "pending-upload.txt")).apply {
                writeText("pending")
            }
        return Bundle().apply {
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = listOf(staged.absolutePath),
                    isDataReady = true,
                    pendingRemote = RemoteItem("drive", "local"),
                    pendingTargetPath = "/folder",
                ),
            )
        }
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
                .visible()
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_preflight_failed))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertNull(
                "Preflight failures should be shown in Compose status instead of an alert dialog",
                ShadowDialog.getLatestDialog(),
            )
            assertFalse(activity.isFinishing)
            assertEquals(
                View.GONE,
                activity.findViewById<View>(R.id.sharing_loading).visibility,
            )
            assertNull(activity.supportFragmentManager.findFragmentById(R.id.flFragment))

            clickStatusAction(activity, SharingStatusTags.ERROR_RETRY)
            awaitCondition {
                activity.supportFragmentManager.findFragmentById(R.id.flFragment) != null &&
                    activity.findViewById<View>(R.id.sharing_loading).visibility == View.GONE
            }
            assertEquals(2, dumpCalls.get())
            assertFalse(activity.isFinishing)
            assertNull(statusNode(activity, SharingStatusTags.ERROR))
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
                .visible()
        val activity = controller.get()
        try {
            assertTrue(dumpStarted.await(5, TimeUnit.SECONDS))
            controller.pause().stop()
            releaseDump.countDown()
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertNull(statusNode(activity, SharingStatusTags.ERROR))
            assertNull(ShadowDialog.getLatestDialog())
            assertFalse(activity.isFinishing)

            controller.start().resume()
            controller.visible()
            awaitStatusText(activity, context.getString(R.string.share_error_preflight_failed))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertNull(ShadowDialog.getLatestDialog())
            assertFalse(activity.isFinishing)

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            assertTrue(activity.isFinishing)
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
    @Suppress("LongMethod")
    fun restoredPreflightFailureAfterCopyCompletesSurvivesRecreationWithoutReloadingUntilRetry() {
        val dumpStarted = CountDownLatch(1)
        val releaseDump = CountDownLatch(1)
        val extraDumpStarted = CountDownLatch(1)
        val dumpCalls = AtomicInteger(0)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    if (dumpCalls.incrementAndGet() == 1) {
                        dumpStarted.countDown()
                        TestProcess(
                            outputText = "not json",
                            onWait = { releaseDump.await(5, TimeUnit.SECONDS) },
                        )
                    } else {
                        extraDumpStarted.countDown()
                        TestProcess(outputText = """{"drive":{"type":"local"}}""")
                    }
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val uri = Uri.parse("content://share/restored-preflight-${System.nanoTime()}.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { "payload".byteInputStream() }
        val intent = sendIntent(uri)
        val firstController =
            Robolectric
                .buildActivity(SharingActivity::class.java, intent)
                .create()
                .start()
                .resume()
                .visible()
        val firstActivity = firstController.get()
        var firstDestroyed = false
        try {
            assertTrue(dumpStarted.await(5, TimeUnit.SECONDS))
            awaitCondition {
                statusNode(firstActivity, SharingStatusTags.PROGRESS) == null &&
                    SharedUploadStaging.root(context)?.walkTopDown()?.any { it.isFile && it.length() > 0 } == true
            }
            releaseDump.countDown()
            awaitStatusText(firstActivity, context.getString(R.string.share_error_preflight_failed))
            assertNotNull(statusNode(firstActivity, SharingStatusTags.ERROR))
            assertEquals(1, dumpCalls.get())
            val savedState = Bundle()
            firstController.saveInstanceState(savedState)
            assertTrue(SharingUploadStateStore.restore(savedState).isDataReady)
            assertEquals(ShareFailure.PreflightFailed, SharingStatusStateStore.restore(savedState).failure)
            firstController.pause().stop().destroy()
            firstDestroyed = true

            val secondController =
                Robolectric
                    .buildActivity(SharingActivity::class.java, intent)
                    .create(savedState)
                    .start()
                    .resume()
                    .visible()
            val secondActivity = secondController.get()
            try {
                awaitStatusText(secondActivity, context.getString(R.string.share_error_preflight_failed))
                assertNotNull(statusNode(secondActivity, SharingStatusTags.ERROR))
                assertFalse(secondActivity.isFinishing)
                assertFalse(
                    "Recreating with PreflightFailed must not reload the catalog",
                    extraDumpStarted.await(300, TimeUnit.MILLISECONDS),
                )
                assertEquals(1, dumpCalls.get())
                val recreatedState = Bundle()
                secondController.saveInstanceState(recreatedState)
                assertEquals(
                    ShareFailure.PreflightFailed,
                    SharingStatusStateStore.restore(recreatedState).failure,
                )
                secondController.start().resume().visible()

                clickStatusAction(secondActivity, SharingStatusTags.ERROR_RETRY)
                awaitCondition {
                    dumpCalls.get() == 2 &&
                        secondActivity.supportFragmentManager.findFragmentById(R.id.flFragment) != null &&
                        secondActivity.findViewById<View>(R.id.sharing_loading).visibility == View.GONE
                }
                assertTrue(extraDumpStarted.await(5, TimeUnit.SECONDS))
                awaitCondition { statusNode(secondActivity, SharingStatusTags.ERROR) == null }
                assertFalse(secondActivity.isFinishing)
            } finally {
                secondController.pause().stop().destroy()
            }
        } finally {
            releaseDump.countDown()
            if (!firstDestroyed && !firstActivity.isDestroyed) {
                firstController.pause().stop().destroy()
            }
        }
    }

    @Test(timeout = 15_000)
    @Suppress("LongMethod")
    fun restoredPreflightFailureSurvivesRecreationWhileShareCopyIsInFlight() {
        val extraDumpStarted = CountDownLatch(1)
        val dumpCalls = AtomicInteger(0)
        installRclone(
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    if (dumpCalls.incrementAndGet() == 1) {
                        TestProcess(outputText = "not json")
                    } else {
                        extraDumpStarted.countDown()
                        TestProcess(outputText = """{"drive":{"type":"local"}}""")
                    }
                } else {
                    TestProcess(outputText = "")
                }
            },
        )
        val uri = Uri.parse("content://share/blocked-preflight-${System.nanoTime()}.txt")
        val firstCopyStarted = CountDownLatch(1)
        val releaseFirstCopy = CountDownLatch(1)
        val secondCopyStarted = CountDownLatch(1)
        val releaseSecondCopy = CountDownLatch(1)
        val copyCalls = AtomicInteger(0)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            if (copyCalls.incrementAndGet() == 1) {
                blockingShareStream("first", firstCopyStarted, releaseFirstCopy)
            } else {
                blockingShareStream("second", secondCopyStarted, releaseSecondCopy)
            }
        }
        val intent = sendIntent(uri)
        val firstController =
            Robolectric
                .buildActivity(SharingActivity::class.java, intent)
                .create()
                .start()
                .resume()
                .visible()
        val firstActivity = firstController.get()
        var firstDestroyed = false
        try {
            assertTrue("First share copy should start", firstCopyStarted.await(5, TimeUnit.SECONDS))
            awaitStatusText(firstActivity, context.getString(R.string.share_error_preflight_failed))
            assertNotNull(statusNode(firstActivity, SharingStatusTags.ERROR))
            assertEquals(1, dumpCalls.get())
            val savedState = Bundle()
            firstController.saveInstanceState(savedState)
            val savedUpload = SharingUploadStateStore.restore(savedState)
            assertFalse("Saved share should still be copying", savedUpload.isDataReady)
            assertEquals(ShareFailure.PreflightFailed, SharingStatusStateStore.restore(savedState).failure)
            firstController.pause().stop().destroy()
            firstDestroyed = true
            releaseFirstCopy.countDown()

            val secondController =
                Robolectric
                    .buildActivity(SharingActivity::class.java, intent)
                    .create(savedState)
                    .start()
                    .resume()
                    .visible()
            val secondActivity = secondController.get()
            try {
                assertTrue(
                    "Restored activity should restart the share copy",
                    secondCopyStarted.await(5, TimeUnit.SECONDS),
                )
                awaitStatusText(secondActivity, context.getString(R.string.share_error_preflight_failed))
                assertNotNull(statusNode(secondActivity, SharingStatusTags.ERROR))
                assertFalse(secondActivity.isFinishing)
                assertFalse(
                    "Restored PreflightFailed must not start catalog load while share copy is in flight",
                    extraDumpStarted.await(300, TimeUnit.MILLISECONDS),
                )
                assertEquals(1, dumpCalls.get())
                val downloadingState = Bundle()
                secondController.saveInstanceState(downloadingState)
                assertEquals(
                    ShareFailure.PreflightFailed,
                    SharingStatusStateStore.restore(downloadingState).failure,
                )

                releaseSecondCopy.countDown()
                awaitCondition {
                    val state = Bundle()
                    secondController.saveInstanceState(state)
                    SharingUploadStateStore.restore(state).isDataReady
                }
                assertNotNull(statusNode(secondActivity, SharingStatusTags.ERROR))
                assertFalse(secondActivity.isFinishing)
                assertFalse(extraDumpStarted.await(100, TimeUnit.MILLISECONDS))
                assertEquals(1, dumpCalls.get())
                val completedState = Bundle()
                secondController.saveInstanceState(completedState)
                assertTrue(SharingUploadStateStore.restore(completedState).isDataReady)
                assertEquals(
                    ShareFailure.PreflightFailed,
                    SharingStatusStateStore.restore(completedState).failure,
                )
            } finally {
                releaseSecondCopy.countDown()
                secondController.pause().stop().destroy()
            }
        } finally {
            releaseFirstCopy.countDown()
            releaseSecondCopy.countDown()
            if (!firstDestroyed && !firstActivity.isDestroyed) {
                firstController.pause().stop().destroy()
            }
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
