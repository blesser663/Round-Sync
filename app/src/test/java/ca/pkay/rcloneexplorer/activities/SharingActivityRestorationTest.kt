package ca.pkay.rcloneexplorer.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Activities.SharingActivity
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SharingActivityRestorationTest {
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
            // WorkManager is a process singleton and may already be initialized in this sandbox.
            Log.d("SharingActivityRestorationTest", "WorkManager already initialized", e)
        }
    }

    @After
    fun tearDown() {
        rcloneInstallation?.close()
        rcloneInstallation = null
        configFile.delete()
        ShadowDialog.reset()
        ShadowContentResolver.reset()
    }

    private fun installConfiguredRclone() {
        val rclone =
            Rclone(
                context,
                ProcessExecutor { args, _ ->
                    val output =
                        if (args.contains("dump")) """{"drive":{"type":"local"}}""" else ""
                    TestProcess(outputText = output)
                },
            )
        rcloneInstallation = installTestRclone(application, rclone)
        configFile.writeText("[drive]\ntype = local\n")
    }

    private fun sendIntent(uri: Uri): Intent =
        Intent(context, SharingActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
        }

    private fun savedUploadState(): Bundle =
        Bundle().apply {
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = true,
                    pendingRemote = null,
                    pendingTargetPath = null,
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

    @Test
    fun securityExceptionWhileOpeningSharedFileFinishesWithoutConfigurationAlert() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/denied.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            throw SecurityException("denied")
        }
        val controller = Robolectric.buildActivity(SharingActivity::class.java, sendIntent(uri)).create()
        val activity = controller.get()
        try {
            awaitCondition { activity.isFinishing }

            assertTrue(activity.isFinishing)
            assertNull(ShadowDialog.getLatestDialog())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun rotationDuringInFlightCopyCopiesAgainAndIgnoresCancelledCopy() {
        installConfiguredRclone()
        val fileName = "share-rotated-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstClosed = CountDownLatch(1)
        val copies = AtomicInteger()
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            if (copies.getAndIncrement() == 0) {
                object : InputStream() {
                    private var returned = false

                    override fun read(): Int {
                        if (!returned) {
                            firstEntered.countDown()
                            releaseFirst.await(5, TimeUnit.SECONDS)
                            returned = true
                            return 'x'.code
                        }
                        return -1
                    }

                    override fun close() {
                        firstClosed.countDown()
                    }
                }
            } else {
                "second".byteInputStream()
            }
        }
        val intent = sendIntent(uri)
        val firstController = Robolectric.buildActivity(SharingActivity::class.java, intent).create()
        var firstDestroyed = false
        try {
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS))
            val savedState = Bundle()
            firstController.saveInstanceState(savedState)
            val saved = SharingUploadStateStore.restore(savedState)
            assertFalse(saved.isDataReady)
            assertTrue(saved.uploadList.isEmpty())

            firstController.pause().stop().destroy()
            firstDestroyed = true

            val secondController =
                Robolectric.buildActivity(SharingActivity::class.java, intent).create(savedState)
            val secondActivity = secondController.get()
            try {
                awaitCondition {
                    val state = Bundle()
                    secondController.saveInstanceState(state)
                    val restored = SharingUploadStateStore.restore(state)
                    restored.isDataReady && restored.uploadList.size == 1
                }
                val copiedFile = File(context.externalCacheDir, fileName)
                assertEquals("second", copiedFile.readText())

                releaseFirst.countDown()
                assertTrue(firstClosed.await(5, TimeUnit.SECONDS))
                idleMain()
                Thread.sleep(50)
                idleMain()
                assertEquals("second", copiedFile.readText())
                assertFalse(secondActivity.isFinishing)
            } finally {
                releaseFirst.countDown()
                secondController.pause().stop().destroy()
            }
        } finally {
            releaseFirst.countDown()
            if (!firstDestroyed) firstController.destroy()
        }
    }

    @Test
    fun restoredReadyPendingUploadFinishesAndClearsPendingState() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/ready-${System.nanoTime()}.txt")
        val savedState = Bundle()
        SharingUploadStateStore.save(
            savedState,
            SharingUploadState(
                uploadList = emptyList(),
                isDataReady = true,
                pendingRemote = RemoteItem("drive", "local"),
                pendingTargetPath = "/folder",
            ),
        )
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(uri),
                ).create(savedState)
        val activity = controller.get()
        try {
            awaitCondition { activity.isFinishing }

            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
            idleMain()
            assertNull(
                activity.supportFragmentManager.findFragmentByTag("loading dialog"),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun restoredPendingUploadWaitsForInFlightCopyBeforeFinishing() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/await-copy-${System.nanoTime()}.txt")
        val copyStarted = CountDownLatch(1)
        val releaseCopy = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            object : InputStream() {
                private var waited = false

                override fun read(): Int {
                    if (!waited) {
                        waited = true
                        copyStarted.countDown()
                        releaseCopy.await(5, TimeUnit.SECONDS)
                        return 'x'.code
                    }
                    return -1
                }
            }
        }
        val savedState = Bundle()
        SharingUploadStateStore.save(
            savedState,
            SharingUploadState(
                uploadList = emptyList(),
                isDataReady = false,
                pendingRemote = RemoteItem("drive", "local"),
                pendingTargetPath = "/folder",
            ),
        )
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(uri),
                ).create(savedState)
        val activity = controller.get()
        try {
            assertTrue(copyStarted.await(5, TimeUnit.SECONDS))
            idleMain()
            assertFalse(activity.isFinishing)
            val waitingState = Bundle()
            controller.saveInstanceState(waitingState)
            val waiting = SharingUploadStateStore.restore(waitingState)
            assertTrue(waiting.hasPendingUpload)
            assertFalse(waiting.isDataReady)

            releaseCopy.countDown()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(5_000)
            while (!activity.isFinishing && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            assertTrue(activity.isFinishing)

            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
            assertEquals(1, restored.uploadList.size)
        } finally {
            releaseCopy.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun restoredLoadingDialogCancelsPendingUploadThroughNewActivityListener() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/pending-${System.nanoTime()}.txt")
        val releaseInput = CountDownLatch(1)
        val inputClosed = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            object : InputStream() {
                override fun read(): Int {
                    releaseInput.await(5, TimeUnit.SECONDS)
                    return -1
                }

                override fun close() {
                    inputClosed.countDown()
                }
            }
        }
        val savedState = Bundle()
        SharingUploadStateStore.save(
            savedState,
            SharingUploadState(
                uploadList = emptyList(),
                isDataReady = false,
                pendingRemote = RemoteItem("drive", "local"),
                pendingTargetPath = "/folder",
            ),
        )
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(uri),
                ).create(savedState)
        val activity = controller.get()
        try {
            var dialog: LoadingDialog? = null
            awaitCondition {
                idleMain()
                dialog =
                    activity.supportFragmentManager
                        .findFragmentByTag("loading dialog") as? LoadingDialog
                dialog != null
            }
            val loadingDialog = dialog!!
            val listenerField = LoadingDialog::class.java.getDeclaredField("listener")
            listenerField.isAccessible = true
            val listener = listenerField.get(loadingDialog) as LoadingDialog.OnNegative?
            assertNotNull(listener)

            listener!!.onNegative()
            awaitCondition {
                activity.supportFragmentManager.findFragmentByTag("loading dialog") == null
            }

            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
            assertFalse(activity.isFinishing)
        } finally {
            releaseInput.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun restoredOrphanLoadingDialogWithoutPendingUploadIsDismissed() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/orphan-${System.nanoTime()}.txt")
        val firstController =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(uri),
                ).create(savedUploadState())
        val firstActivity = firstController.get()
        var firstDestroyed = false
        var secondController: org.robolectric.android.controller.ActivityController<SharingActivity>? = null
        try {
            LoadingDialog().setTitle("loading").setNegativeButton("cancel").show(
                firstActivity.supportFragmentManager,
                "loading dialog",
            )
            awaitCondition {
                firstActivity.supportFragmentManager.findFragmentByTag("loading dialog") != null
            }
            val stateWithDialog = Bundle()
            firstController.saveInstanceState(stateWithDialog)
            val savedUpload = SharingUploadStateStore.restore(stateWithDialog)
            assertFalse(savedUpload.hasPendingUpload)
            assertNull(savedUpload.pendingRemote)
            assertNull(savedUpload.pendingTargetPath)
            firstController.pause().stop().destroy()
            firstDestroyed = true

            secondController =
                Robolectric
                    .buildActivity(
                        SharingActivity::class.java,
                        sendIntent(uri),
                    ).create(stateWithDialog)
                    .start()
                    .resume()
            val secondActivity = secondController.get()
            awaitCondition {
                secondActivity.supportFragmentManager.findFragmentByTag("loading dialog") == null
            }
            idleMain()
            assertNull(secondActivity.supportFragmentManager.findFragmentByTag("loading dialog"))
            val outState = Bundle()
            secondController.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertFalse(secondActivity.isFinishing)
        } finally {
            secondController?.pause()?.stop()?.destroy()
            if (!firstDestroyed) firstController.destroy()
        }
    }
}
