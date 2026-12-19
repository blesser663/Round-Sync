// Rotation/cancellation scenarios share one Activity controller fixture.
@file:Suppress("LargeClass")

package ca.pkay.rcloneexplorer.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import ca.pkay.rcloneexplorer.Activities.SharingActivity
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TestProcess
import ca.pkay.rcloneexplorer.TestRcloneInstallation
import ca.pkay.rcloneexplorer.installTestRclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.sharing.ShareDestinationSummary
import ca.pkay.rcloneexplorer.sharing.ShareFailure
import ca.pkay.rcloneexplorer.sharing.SharingStatusStateStore
import ca.pkay.rcloneexplorer.sharing.SharingStatusTags
import ca.pkay.rcloneexplorer.sharing.SharingStatusUiState
import ca.pkay.rcloneexplorer.sharing.allSemanticsNodes
import ca.pkay.rcloneexplorer.sharing.awaitStatusNode
import ca.pkay.rcloneexplorer.sharing.awaitStatusText
import ca.pkay.rcloneexplorer.sharing.clickStatusAction
import ca.pkay.rcloneexplorer.sharing.hasStatusText
import ca.pkay.rcloneexplorer.sharing.statusNode
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.workmanager.EphemeralWorker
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
import org.robolectric.android.controller.ActivityController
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

    private fun blockingStream(
        content: String,
        entered: CountDownLatch,
        release: CountDownLatch,
        closed: CountDownLatch,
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

            override fun close() {
                closed.countDown()
            }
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

    private fun awaitConditionWithTimers(
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            idleMain()
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            check(System.nanoTime() < deadline) { "Timed out waiting for timed condition" }
            Thread.sleep(5)
        }
        idleMain()
    }

    @Test
    fun securityExceptionWhileOpeningSharedFileShowsActionablePermissionErrorUntilClosed() {
        installConfiguredRclone()
        val fileName = "denied-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            throw SecurityException("denied")
        }
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(uri))
                .create()
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_permission))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertTrue(hasStatusText(activity, context.getString(R.string.share_error_file, fileName)))
            assertNull(ShadowDialog.getLatestDialog())
            assertFalse("Permission errors must stay visible until the user closes them", activity.isFinishing)
            assertTrue(stagingFiles().isEmpty())
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertTrue(restored.uploadList.isEmpty())
            assertTrue(restored.isDataReady)

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            awaitCondition { activity.isFinishing }
            assertTrue(activity.isFinishing)
            assertTrue(stagingFiles().isEmpty())
        } finally {
            controller.pause().stop().destroy()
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
        val staged =
            requireNotNull(SharedUploadStaging.createStagingFile(context, "ready-upload.txt")).apply {
                writeText("ready")
            }
        val savedState = Bundle()
        SharingUploadStateStore.save(
            savedState,
            SharingUploadState(
                uploadList = listOf(staged.absolutePath),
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
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_duplicates))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertNull(statusNode(activity, SharingStatusTags.PROGRESS))
            assertFalse("Duplicate batches must wait for the user to close the error", activity.isFinishing)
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

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            awaitCondition { activity.isFinishing }
            assertTrue(activity.isFinishing)
            assertEquals(worksBefore, ephemeralWorkRequestCount())
            assertTrue(stagingFiles().isEmpty())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedCopyDoesNotQueuePartialBatchOrLeaveStagedFiles() {
        installConfiguredRclone()
        val goodUri = Uri.parse("content://share/good-${System.nanoTime()}.txt")
        val badUri = Uri.parse("content://share/bad-${System.nanoTime()}.txt")
        val badName = requireNotNull(badUri.lastPathSegment)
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
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_permission))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertTrue(hasStatusText(activity, context.getString(R.string.share_error_file, badName)))
            assertFalse(activity.isFinishing)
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

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            awaitCondition { activity.isFinishing }
            assertTrue(activity.isFinishing)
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
    fun genericCopyFailureShowsCopyErrorMessageUntilClosed() {
        installConfiguredRclone()
        val fileName = "missing-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        // No stream is registered for this URI, so opening it fails with an IOException.
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(uri))
                .create()
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_copy_failed))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertTrue(hasStatusText(activity, context.getString(R.string.share_error_file, fileName)))
            assertFalse(activity.isFinishing)
            assertTrue(stagingFiles().isEmpty())
            assertEquals(worksBefore, ephemeralWorkRequestCount())

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            awaitCondition { activity.isFinishing }
            assertTrue(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Suppress("LongMethod")
    fun preparingStatusShowsCountCurrentFileAndCancelCleansStagedFiles() {
        installConfiguredRclone()
        val firstName = "first-${System.nanoTime()}.txt"
        val secondName = "second-${System.nanoTime()}.txt"
        val firstUri = Uri.parse("content://share/$firstName")
        val secondUri = Uri.parse("content://share/$secondName")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(firstUri) {
            blockingStream("first", entered, release, closed)
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(secondUri) {
            "second".byteInputStream()
        }
        val worksBefore = ephemeralWorkRequestCount()
        val controller =
            Robolectric
                .buildActivity(
                    SharingActivity::class.java,
                    sendMultipleIntent(listOf(firstUri, secondUri)),
                ).create()
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            awaitStatusNode(activity, SharingStatusTags.PROGRESS)
            val count = awaitStatusNode(activity, SharingStatusTags.PROGRESS_COUNT)
            assertTrue(
                count.hasText(
                    context.getString(R.string.share_status_progress_count, 0, 2),
                ),
            )
            val current = awaitStatusNode(activity, SharingStatusTags.CURRENT_FILE)
            assertTrue(
                current.hasText(
                    context.getString(R.string.share_status_progress_current, firstName),
                ),
            )
            assertTrue(
                allSemanticsNodes(activity).any { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
            )
            assertNotNull(awaitStatusNode(activity, SharingStatusTags.CANCEL))
            assertTrue(stagingFiles().isNotEmpty())
            assertFalse(activity.isFinishing)

            clickStatusAction(activity, SharingStatusTags.CANCEL)
            awaitCondition { statusNode(activity, SharingStatusTags.ROOT) == null }
            assertNull(statusNode(activity, SharingStatusTags.PROGRESS))
            assertNull(statusNode(activity, SharingStatusTags.ERROR))
            assertTrue(stagingFiles().isEmpty())
            assertFalse(activity.isFinishing)
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertTrue(restored.isDataReady)
            assertTrue(restored.uploadList.isEmpty())
            assertFalse(restored.hasPendingUpload)
            assertEquals(worksBefore, ephemeralWorkRequestCount())

            release.countDown()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            idleMain()
            Thread.sleep(50)
            idleMain()
            assertTrue(stagingFiles().isEmpty())
            assertNull(statusNode(activity, SharingStatusTags.ROOT))
            assertNull(statusNode(activity, SharingStatusTags.PROGRESS))
            assertNull(statusNode(activity, SharingStatusTags.ERROR))
            assertFalse(activity.isFinishing)
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Suppress("LongMethod")
    fun statusShowsSelectedDestinationWhilePreparingAndQueuesAfterCopyFinishes() {
        installConfiguredRclone()
        val fileName = "destination-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        val remote = RemoteItem("drive", "local").apply { displayName = "My Local" }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            blockingStream("payload", entered, release, closed)
        }
        val controller =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(uri))
                .create()
                .start()
                .resume()
                .visible()
        val activity = controller.get()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            awaitStatusNode(activity, SharingStatusTags.PROGRESS)
            assertNull(statusNode(activity, SharingStatusTags.DESTINATION))

            activity.onShareDestinationSelected(remote, "/photos", true)
            idleMain()
            val expectedDestination =
                context.getString(R.string.share_status_destination_value, "My Local", "/photos")
            awaitStatusText(activity, expectedDestination)
            val destination = awaitStatusNode(activity, SharingStatusTags.DESTINATION)
            assertTrue(destination.hasText(expectedDestination))
            assertNotNull(awaitStatusNode(activity, SharingStatusTags.CANCEL))
            assertFalse(activity.isFinishing)
            val pendingState = Bundle()
            controller.saveInstanceState(pendingState)
            val pending = SharingUploadStateStore.restore(pendingState)
            assertTrue(pending.hasPendingUpload)
            assertEquals("/photos", pending.pendingTargetPath)

            release.countDown()
            awaitConditionWithTimers { activity.isFinishing }
            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restored = SharingUploadStateStore.restore(outState)
            assertFalse(restored.hasPendingUpload)
            assertNull(restored.pendingRemote)
            assertNull(restored.pendingTargetPath)
            assertEquals(1, restored.uploadList.size)
            assertEquals(fileName, File(restored.uploadList.single()).name)
        } finally {
            release.countDown()
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Suppress("LongMethod")
    fun simultaneousSharesStageIsolatedFilesAndCleanupOnlyOwnedShare() {
        installConfiguredRclone()
        val fileName = "simultaneous-${System.nanoTime()}.txt"
        val firstUri = Uri.parse("content://share-a/$fileName")
        val secondUri = Uri.parse("content://share-b/$fileName")
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstClosed = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val secondClosed = CountDownLatch(1)
        shadowOf(context.contentResolver).registerInputStreamSupplier(firstUri) {
            blockingStream("alpha", firstEntered, releaseFirst, firstClosed)
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(secondUri) {
            blockingStream("beta", secondEntered, releaseSecond, secondClosed)
        }
        val firstController =
            Robolectric
                .buildActivity(SharingActivity::class.java, sendIntent(firstUri))
                .create()
                .start()
                .resume()
        val firstActivity = firstController.get()
        var firstDestroyed = false
        var secondController: org.robolectric.android.controller.ActivityController<SharingActivity>? = null
        try {
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS))
            secondController =
                Robolectric
                    .buildActivity(SharingActivity::class.java, sendIntent(secondUri))
                    .create()
                    .start()
                    .resume()
            val secondActivity = secondController.get()
            assertTrue(secondEntered.await(5, TimeUnit.SECONDS))
            assertEquals(2, stagingFiles().size)

            releaseFirst.countDown()
            releaseSecond.countDown()
            awaitCondition {
                readyStagedPath(firstController) != null &&
                    readyStagedPath(secondController) != null
            }
            val firstPath = requireNotNull(readyStagedPath(firstController))
            val secondPath = requireNotNull(readyStagedPath(secondController))
            assertTrue(firstPath != secondPath)
            assertEquals(fileName, File(firstPath).name)
            assertEquals(fileName, File(secondPath).name)
            assertEquals("alpha", File(firstPath).readText())
            assertEquals("beta", File(secondPath).readText())
            assertFalse(firstActivity.isFinishing)
            assertFalse(secondActivity.isFinishing)
            assertTrue(firstClosed.await(5, TimeUnit.SECONDS))
            assertTrue(secondClosed.await(5, TimeUnit.SECONDS))

            firstController.pause().stop().destroy()
            firstDestroyed = true
            idleMain()
            assertFalse(File(firstPath).exists())
            assertTrue(File(secondPath).exists())
            assertEquals("beta", File(secondPath).readText())
            val secondState = Bundle()
            secondController.saveInstanceState(secondState)
            val restoredSecond = SharingUploadStateStore.restore(secondState)
            assertTrue(restoredSecond.isDataReady)
            assertEquals(listOf(secondPath), restoredSecond.uploadList)
            assertFalse(secondActivity.isFinishing)
        } finally {
            releaseFirst.countDown()
            releaseSecond.countDown()
            secondController?.pause()?.stop()?.destroy()
            if (!firstDestroyed) firstController.pause().stop().destroy()
        }
    }

    private fun launchActivityForTest(
        intent: Intent,
        state: Bundle? = null,
    ): ActivityController<SharingActivity> {
        val builder = Robolectric.buildActivity(SharingActivity::class.java, intent)
        val controller = if (state == null) builder.create() else builder.create(state)
        return controller.start().resume().visible()
    }

    @Suppress("LongMethod", "LongParameterList")
    private fun assertTerminalFailureSurvivesRecreationAndBlocksDestination(
        intentFactory: () -> Intent,
        expectedFailure: ShareFailure,
        expectedMessageRes: Int,
        expectedFileName: String? = null,
        seedState: Bundle? = null,
        expectedDestination: String? = null,
    ) {
        val initialController = launchActivityForTest(intentFactory(), seedState)
        val initial = initialController.get()
        var initialDestroyed = false
        try {
            awaitStatusText(initial, context.getString(expectedMessageRes))
            assertNotNull(statusNode(initial, SharingStatusTags.ERROR))
            expectedFileName?.let { name ->
                assertTrue(hasStatusText(initial, context.getString(R.string.share_error_file, name)))
            }
            expectedDestination?.let { destination ->
                assertTrue(hasStatusText(initial, destination))
            }
            val saved = Bundle()
            initialController.saveInstanceState(saved)
            assertEquals(expectedFailure, SharingStatusStateStore.restore(saved).failure)
            initialController.pause().stop().destroy()
            initialDestroyed = true

            val restoredController = launchActivityForTest(intentFactory(), saved)
            val restored = restoredController.get()
            try {
                awaitStatusText(restored, context.getString(expectedMessageRes))
                assertNotNull(statusNode(restored, SharingStatusTags.ERROR))
                assertNotNull(statusNode(restored, SharingStatusTags.ERROR_CLOSE))
                expectedFileName?.let { name ->
                    assertTrue(hasStatusText(restored, context.getString(R.string.share_error_file, name)))
                }
                expectedDestination?.let { destination ->
                    assertTrue(hasStatusText(restored, destination))
                }
                assertFalse(restored.isFinishing)

                val worksBefore = ephemeralWorkRequestCount()
                restored.onShareDestinationSelected(RemoteItem("drive", "local"), "/blocked", true)
                idleMain()
                shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
                idleMain()
                assertFalse(
                    "Destination selection behind a terminal failure must not finish",
                    restored.isFinishing,
                )
                assertNotNull(
                    "Terminal failure banner must remain visible after blocked selection",
                    statusNode(restored, SharingStatusTags.ERROR),
                )
                assertTrue(hasStatusText(restored, context.getString(expectedMessageRes)))
                assertEquals(worksBefore, ephemeralWorkRequestCount())
                val outState = Bundle()
                restoredController.saveInstanceState(outState)
                assertEquals(expectedFailure, SharingStatusStateStore.restore(outState).failure)
                val restoredUpload = SharingUploadStateStore.restore(outState)
                assertFalse(restoredUpload.hasPendingUpload)
                assertTrue(restoredUpload.uploadList.isEmpty())
            } finally {
                restoredController.pause().stop().destroy()
            }
        } finally {
            if (!initialDestroyed && !initial.isDestroyed) {
                initialController.pause().stop().destroy()
            }
        }
    }

    @Test
    fun duplicateNamesFailureSurvivesRecreationAndBlocksDestination() {
        installConfiguredRclone()
        val fileName = "dup-${System.nanoTime()}.jpg"
        val firstUri = Uri.parse("content://share-one/$fileName")
        val secondUri = Uri.parse("content://share-two/$fileName")
        shadowOf(context.contentResolver).registerInputStreamSupplier(firstUri) {
            "alpha".byteInputStream()
        }
        shadowOf(context.contentResolver).registerInputStreamSupplier(secondUri) {
            "beta".byteInputStream()
        }
        assertTerminalFailureSurvivesRecreationAndBlocksDestination(
            intentFactory = { sendMultipleIntent(listOf(firstUri, secondUri)) },
            expectedFailure = ShareFailure.DuplicateNames,
            expectedMessageRes = R.string.share_error_duplicates,
        )
    }

    @Test
    fun permissionFailureSurvivesRecreationAndBlocksDestination() {
        installConfiguredRclone()
        val fileName = "denied-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            throw SecurityException("denied")
        }
        assertTerminalFailureSurvivesRecreationAndBlocksDestination(
            intentFactory = { sendIntent(uri) },
            expectedFailure = ShareFailure.PermissionLost,
            expectedMessageRes = R.string.share_error_permission,
            expectedFileName = fileName,
        )
    }

    @Test
    fun copyFailureSurvivesRecreationAndBlocksDestination() {
        installConfiguredRclone()
        val fileName = "missing-${System.nanoTime()}.txt"
        val uri = Uri.parse("content://share/$fileName")
        assertTerminalFailureSurvivesRecreationAndBlocksDestination(
            intentFactory = { sendIntent(uri) },
            expectedFailure = ShareFailure.CopyFailed,
            expectedMessageRes = R.string.share_error_copy_failed,
            expectedFileName = fileName,
        )
    }

    @Test
    fun enqueueFailureSurvivesRecreationAndBlocksDestination() {
        installConfiguredRclone()
        val seedState =
            Bundle().apply {
                SharingUploadStateStore.save(
                    this,
                    SharingUploadState(uploadList = emptyList(), isDataReady = true),
                )
                SharingStatusStateStore.save(
                    this,
                    SharingStatusUiState(
                        destination =
                            ShareDestinationSummary(
                                remoteName = "drive",
                                remoteDisplayName = "local",
                                path = "/folder",
                            ),
                        failure = ShareFailure.EnqueueFailed,
                    ),
                )
            }
        val uri = Uri.parse("content://share/enqueue-${System.nanoTime()}.txt")
        val expectedDestination =
            context.getString(R.string.share_status_destination_value, "local", "/folder")
        assertTerminalFailureSurvivesRecreationAndBlocksDestination(
            intentFactory = { sendIntent(uri) },
            expectedFailure = ShareFailure.EnqueueFailed,
            expectedMessageRes = R.string.share_error_enqueue_failed,
            seedState = seedState,
            expectedDestination = expectedDestination,
        )
    }

    @Test
    fun restoredPendingUploadWithEmptyQueueShowsEnqueueErrorInsteadOfFinishing() {
        installConfiguredRclone()
        val savedState =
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
        val uri = Uri.parse("content://share/empty-${System.nanoTime()}.txt")
        val controller = launchActivityForTest(sendIntent(uri), savedState)
        val activity = controller.get()
        try {
            awaitStatusText(activity, context.getString(R.string.share_error_enqueue_failed))
            assertNotNull(statusNode(activity, SharingStatusTags.ERROR))
            assertFalse("Empty pending upload must not finish silently", activity.isFinishing)

            val outState = Bundle()
            controller.saveInstanceState(outState)
            val restoredUpload = SharingUploadStateStore.restore(outState)
            assertFalse(restoredUpload.hasPendingUpload)
            assertTrue(restoredUpload.uploadList.isEmpty())
            assertEquals(ShareFailure.EnqueueFailed, SharingStatusStateStore.restore(outState).failure)

            clickStatusAction(activity, SharingStatusTags.ERROR_CLOSE)
            awaitCondition { activity.isFinishing }
            assertTrue(activity.isFinishing)
        } finally {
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
