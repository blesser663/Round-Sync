// Rotation/cancellation scenarios share one Activity controller fixture.
@file:Suppress("LargeClass")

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
import ca.pkay.rcloneexplorer.workmanager.EphemeralWorker
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        SharedUploadStaging.root(context)?.deleteRecursively()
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

    private fun sendMultipleIntent(uris: List<Uri>): Intent =
        Intent(context, SharingActivity::class.java).apply {
            action = Intent.ACTION_SEND_MULTIPLE
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }

    private fun pendingState(targetPath: String): Bundle =
        Bundle().apply {
            SharingUploadStateStore.save(
                this,
                SharingUploadState(
                    uploadList = emptyList(),
                    isDataReady = false,
                    pendingRemote = RemoteItem("drive", "local"),
                    pendingTargetPath = targetPath,
                ),
            )
        }

    private fun ephemeralWorkRequestCount(): Int =
        WorkManager
            .getInstance(context)
            .getWorkInfosByTag(EphemeralWorker::class.java.name)
            .get(5, TimeUnit.SECONDS)
            .size

    private fun stagingFiles(): List<File> =
        SharedUploadStaging
            .root(context)
            ?.walkTopDown()
            ?.filter { it.isFile }
            ?.toList()
            .orEmpty()

    private fun readyStagedPath(
        controller: org.robolectric.android.controller.ActivityController<SharingActivity>,
    ): String? {
        val outState = Bundle()
        controller.saveInstanceState(outState)
        val restored = SharingUploadStateStore.restore(outState)
        return if (restored.isDataReady && restored.uploadList.size == 1) {
            restored.uploadList.single()
        } else {
            null
        }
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
    @Suppress("LongMethod")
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
                val state = Bundle()
                secondController.saveInstanceState(state)
                val stagedPath = SharingUploadStateStore.restore(state).uploadList.single()
                val copiedFile = File(stagedPath)
                assertTrue(SharedUploadStaging.isOwned(context, copiedFile))
                assertEquals("second", copiedFile.readText())

                releaseFirst.countDown()
                assertTrue(firstClosed.await(5, TimeUnit.SECONDS))
                idleMain()
                Thread.sleep(50)
                idleMain()
                assertEquals("second", copiedFile.readText())
                assertEquals(1, stagingFiles().size)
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
                .start()
                .resume()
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
    @Suppress("LongMethod")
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
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue(copyStarted.await(5, TimeUnit.SECONDS))
            awaitCondition {
                activity.supportFragmentManager.findFragmentByTag("loading dialog") != null
            }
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
                .start()
                .resume()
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
            dialog!!.onNegativeClicked()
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

    @Test
    @Suppress("LongMethod")
    fun equalDisplayNamesUseDistinctStagedFilesWithOriginalBytesAcrossRecreation() {
        installConfiguredRclone()
        val firstUri = Uri.parse("content://share-a/image.jpg")
        val secondUri = Uri.parse("content://share-b/image.jpg")
        shadowOf(context.contentResolver).registerInputStreamSupplier(firstUri) {
            "alpha".byteInputStream()
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(secondUri) {
            "beta".byteInputStream()
        }
        val firstSaved = Bundle()
        SharingUploadStateStore.save(
            firstSaved,
            SharingUploadState(uploadList = emptyList(), isDataReady = false),
        )
        val firstController =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(firstUri),
                ).create(firstSaved)
        var firstDestroyed = false
        var secondController: org.robolectric.android.controller.ActivityController<SharingActivity>? = null
        try {
            // Start from a not-yet-ready state so the activity copies the URI.
            awaitCondition {
                val outState = Bundle()
                firstController.saveInstanceState(outState)
                SharingUploadStateStore.restore(outState).isDataReady &&
                    SharingUploadStateStore.restore(outState).uploadList.size == 1
            }
            val firstState = Bundle()
            firstController.saveInstanceState(firstState)
            val firstPath = SharingUploadStateStore.restore(firstState).uploadList.single()
            assertEquals("alpha", File(firstPath).readText())

            val secondSaved = Bundle()
            SharingUploadStateStore.save(
                secondSaved,
                SharingUploadState(uploadList = emptyList(), isDataReady = false),
            )
            secondController =
                Robolectric
                    .buildActivity(
                        SharingActivity::class.java,
                        sendIntent(secondUri),
                    ).create(secondSaved)
            awaitCondition {
                val outState = Bundle()
                secondController!!.saveInstanceState(outState)
                val restored = SharingUploadStateStore.restore(outState)
                restored.isDataReady && restored.uploadList.size == 1
            }
            val secondState = Bundle()
            secondController.saveInstanceState(secondState)
            val secondPath = SharingUploadStateStore.restore(secondState).uploadList.single()
            assertTrue(firstPath != secondPath)
            assertEquals("image.jpg", File(firstPath).name)
            assertEquals("image.jpg", File(secondPath).name)
            assertEquals("alpha", File(firstPath).readText())
            assertEquals("beta", File(secondPath).readText())
            assertEquals(
                listOf("image.jpg"),
                secondState.getStringArrayList("ca.pkay.rcexplorer.SharingActivity.UPLOAD_NAMES"),
            )

            // Abandoning the first activity removes only its unqueued staged file.
            firstController.pause().stop().destroy()
            firstDestroyed = true
            assertFalse(File(firstPath).exists())
            assertTrue(File(secondPath).exists())

            // Recreating the second activity keeps its staged file and names intact.
            secondController.recreate()
            val recreatedSaved = Bundle()
            secondController.saveInstanceState(recreatedSaved)
            val restored = SharingUploadStateStore.restore(recreatedSaved)
            assertEquals(listOf(secondPath), restored.uploadList)
            assertEquals("beta", File(restored.uploadList.single()).readText())
            assertEquals(
                listOf("image.jpg"),
                recreatedSaved.getStringArrayList("ca.pkay.rcexplorer.SharingActivity.UPLOAD_NAMES"),
            )
            assertFalse(secondController.get().isFinishing)

            secondController.pause().stop().destroy()
            secondController = null
            assertFalse(File(secondPath).exists())
        } finally {
            secondController?.pause()?.stop()?.destroy()
            if (!firstDestroyed) firstController.pause().stop().destroy()
        }
    }

    @Test
    fun duplicateDestinationNamesInOneBatchAreRejectedWithoutQueueingOrStaging() {
        installConfiguredRclone()
        val firstUri = Uri.parse("content://share-one/image.jpg")
        val secondUri = Uri.parse("content://share-two/image.jpg")
        shadowOf(context.contentResolver).registerInputStreamSupplier(firstUri) {
            "alpha".byteInputStream()
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(secondUri) {
            "beta".byteInputStream()
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendMultipleIntent(listOf(firstUri, secondUri)),
                ).create(pendingState("/folder"))
        val activity = controller.get()
        try {
            awaitCondition { activity.isFinishing }
            idleMain()
            Thread.sleep(50)
            idleMain()
            assertEquals(worksBefore, ephemeralWorkRequestCount())
            assertTrue(stagingFiles().isEmpty())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedCopyDoesNotQueuePartialBatchOrLeaveStagedFiles() {
        installConfiguredRclone()
        val goodUri = Uri.parse("content://share/good.txt")
        val badUri = Uri.parse("content://share/bad.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(goodUri) {
            "good".byteInputStream()
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(badUri) {
            throw SecurityException("denied")
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendMultipleIntent(listOf(goodUri, badUri)),
                ).create(pendingState("/folder"))
        val activity = controller.get()
        try {
            awaitCondition { activity.isFinishing }
            idleMain()
            Thread.sleep(50)
            idleMain()
            assertEquals(worksBefore, ephemeralWorkRequestCount())
            assertTrue(stagingFiles().isEmpty())
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertTrue(restored.uploadList.isEmpty())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun finishingAfterCopyBeforeDestinationDeletesUnqueuedStagedFile() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/finish-${System.nanoTime()}.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            "finish-payload".byteInputStream()
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric.buildActivity(SharingActivity::class.java, sendIntent(uri)).create()
        val activity = controller.get()
        try {
            awaitCondition { readyStagedPath(controller) != null }
            val staged = File(requireNotNull(readyStagedPath(controller)))
            assertTrue(staged.exists())
            activity.finish()
            idleMain()
            assertTrue(activity.isFinishing)
            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
            assertTrue(stagingFiles().isEmpty())
            assertEquals(worksBefore, ephemeralWorkRequestCount())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun backPressAfterCopyBeforeDestinationDeletesUnqueuedStagedFile() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/back-${System.nanoTime()}.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            "back-payload".byteInputStream()
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(uri))
                .setup()
        val activity = controller.get()
        try {
            awaitCondition {
                stagingFiles().singleOrNull()?.let { file ->
                    file.isFile && file.readText() == "back-payload"
                } == true
            }
            idleMain()
            val staged = stagingFiles().single()
            assertEquals("back-payload", staged.readText())
            assertFalse(activity.isFinishing)

            activity.onBackPressedDispatcher.onBackPressed()
            awaitCondition { activity.isFinishing }
            idleMain()

            assertTrue(activity.isFinishing)
            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
            assertTrue(stagingFiles().isEmpty())
            assertEquals(worksBefore, ephemeralWorkRequestCount())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun destroyingActivityAfterCopyBeforeQueueDeletesUnqueuedStagedFile() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/destroy-${System.nanoTime()}.txt")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            "destroy-payload".byteInputStream()
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric.buildActivity(SharingActivity::class.java, sendIntent(uri)).create()
        var destroyed = false
        try {
            awaitCondition { readyStagedPath(controller) != null }
            val staged = File(requireNotNull(readyStagedPath(controller)))
            assertTrue(staged.exists())

            controller.pause().stop().destroy()
            destroyed = true
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
            assertTrue(stagingFiles().isEmpty())
            assertEquals(worksBefore, ephemeralWorkRequestCount())
        } finally {
            if (!destroyed) controller.pause().stop().destroy()
        }
    }

    @Test
    @Suppress("LongMethod")
    fun cancellingPendingUploadStopsAndCleansInFlightCopy() {
        installConfiguredRclone()
        val uri = Uri.parse("content://share/cancel-copy-${System.nanoTime()}.txt")
        val copyStarted = CountDownLatch(1)
        val releaseInput = CountDownLatch(1)
        val inputClosed = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            object : InputStream() {
                override fun read(): Int {
                    copyStarted.countDown()
                    releaseInput.await(5, TimeUnit.SECONDS)
                    return -1
                }

                override fun close() {
                    inputClosed.countDown()
                }
            }
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(uri))
                .create(pendingState("/folder"))
                .start()
                .resume()
        val activity = controller.get()
        try {
            assertTrue(copyStarted.await(5, TimeUnit.SECONDS))
            var dialog: LoadingDialog? = null
            awaitCondition {
                idleMain()
                dialog =
                    activity.supportFragmentManager
                        .findFragmentByTag("loading dialog") as? LoadingDialog
                dialog != null
            }
            awaitCondition { stagingFiles().isNotEmpty() }
            val staged = stagingFiles().single()
            assertTrue(staged.exists())

            dialog!!.onNegativeClicked()
            awaitCondition {
                activity.supportFragmentManager.findFragmentByTag("loading dialog") == null
            }
            assertFalse(staged.exists())
            assertFalse(staged.parentFile!!.exists())
            assertTrue(stagingFiles().isEmpty())
            assertEquals(worksBefore, ephemeralWorkRequestCount())

            releaseInput.countDown()
            assertTrue(inputClosed.await(5, TimeUnit.SECONDS))
            idleMain()
            Thread.sleep(50)
            idleMain()

            assertTrue(stagingFiles().isEmpty())
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertTrue(restored.uploadList.isEmpty())
            assertFalse(activity.isFinishing)
        } finally {
            releaseInput.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun destroyingRestoredLegacyExternalCacheStagingCleansOnlyOwnedPath() {
        installConfiguredRclone()
        val externalCache = requireNotNull(context.externalCacheDir)
        val suffix = System.nanoTime()
        val legacy =
            File(externalCache, "legacy-share-$suffix.txt").apply {
                writeText("legacy")
            }
        val sibling =
            File(externalCache, "unrelated-cache-$suffix.txt").apply {
                writeText("keep")
            }
        val savedState = Bundle()
        SharingUploadStateStore.save(
            savedState,
            SharingUploadState(
                uploadList = listOf(legacy.absolutePath),
                isDataReady = true,
                pendingRemote = null,
                pendingTargetPath = null,
            ),
        )
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendIntent(Uri.parse("content://share/unused")),
                ).create(savedState)
        try {
            assertTrue(legacy.exists())
            assertTrue(sibling.exists())
            controller.pause().stop().destroy()
            idleMain()

            assertFalse(legacy.exists())
            assertTrue(sibling.exists())
        } finally {
            legacy.delete()
            sibling.delete()
        }
    }
}
