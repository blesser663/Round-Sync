package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
class ExplorerFileOpenCoordinatorTest {
    private val applicationContext: Context = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String = "photo.txt",
        mimeType: String = "text/plain",
    ) = FileItem(remote, name, name, 10, "2026-06-01T00:00:00Z", mimeType, false, false)

    @Test
    fun defaultOpenPlanStreamsAudioAndVideoAndDownloadsOtherTypes() {
        val video = explorerFileOpenPlan(ExplorerOpenMode.DEFAULT, "video/mp4")
        assertTrue(video.stream)
        assertEquals(-1, video.openAs)
        val audio = explorerFileOpenPlan(ExplorerOpenMode.DEFAULT, "audio/mpeg")
        assertTrue(audio.stream)
        val document = explorerFileOpenPlan(ExplorerOpenMode.DEFAULT, "application/pdf")
        assertFalse(document.stream)
        assertEquals(-1, document.openAs)
    }

    @Test
    fun explicitOpenModesMapToExpectedOpenAsModes() {
        assertEquals(
            ExplorerFileOpenPlan(false, FileOpenCoordinator.OPEN_AS_TEXT),
            explorerFileOpenPlan(ExplorerOpenMode.TEXT, "text/plain"),
        )
        assertEquals(
            ExplorerFileOpenPlan(false, FileOpenCoordinator.OPEN_AS_IMAGE),
            explorerFileOpenPlan(ExplorerOpenMode.IMAGE, "image/png"),
        )
        assertEquals(
            ExplorerFileOpenPlan(true, FileOpenCoordinator.OPEN_AS_AUDIO),
            explorerFileOpenPlan(ExplorerOpenMode.AUDIO, "audio/mpeg"),
        )
        assertEquals(
            ExplorerFileOpenPlan(true, FileOpenCoordinator.OPEN_AS_VIDEO),
            explorerFileOpenPlan(ExplorerOpenMode.VIDEO, "video/mp4"),
        )
    }

    @Test
    fun openFileRoutesDefaultMediaToStreamAndOtherFilesToDownload() {
        val harness = Harness(applicationContext)
        val video = file("clip.mp4", "video/mp4")
        harness.coordinator().openFile(video, ExplorerOpenMode.DEFAULT)
        assertEquals(listOf(0), harness.operations.streamOpenAs)
        assertTrue(harness.operations.downloadCalls.isEmpty())

        val secondHarness = Harness(applicationContext)
        val text = file("notes.txt", "text/plain")
        secondHarness.coordinator().openFile(text, ExplorerOpenMode.DEFAULT)
        assertEquals(1, secondHarness.operations.downloadCalls.size)
        assertTrue(secondHarness.operations.streamOpenAs.isEmpty())
    }

    @Test
    fun missingContextDoesNotCreateDialogsOrStartOperations() {
        val harness = Harness(applicationContext)
        harness.context = null
        harness.coordinator().openFile(file(), ExplorerOpenMode.DEFAULT)
        assertTrue(harness.specs.isEmpty())
        assertTrue(harness.dialogs.isEmpty())
        assertTrue(harness.operations.downloadCalls.isEmpty())
        assertTrue(harness.operations.streamOpenAs.isEmpty())
    }

    @Test
    fun downloadSuccessCreatesIntentLaunchesItAndDismissesDialog() {
        val harness = Harness(applicationContext)
        val downloadedFile = File(applicationContext.cacheDir, "notes.txt")
        val viewIntent = Intent(Intent.ACTION_VIEW)
        harness.operations.downloadResult = downloadedFile
        harness.operations.openIntentResult = viewIntent
        val item = file("notes.txt", "text/plain")

        harness.coordinator().openFile(item, ExplorerOpenMode.TEXT)

        assertEquals(
            ExplorerLoadingDialogSpec(
                titleRes = R.string.loading_file,
                negativeButtonRes = R.string.cancel,
            ),
            harness.specs.single(),
        )
        val call = harness.operations.downloadCalls.single()
        assertEquals(remote, call.environment.remote)
        assertEquals(item, call.fileItem)
        val openCall = harness.operations.openIntentCalls.single()
        assertEquals(downloadedFile, openCall.file)
        assertEquals("text/plain", openCall.mimeType)
        assertEquals(FileOpenCoordinator.OPEN_AS_TEXT, openCall.openAs)
        assertEquals(listOf(applicationContext to viewIntent), harness.launchedOpenIntents)
        val dialog = harness.dialogs.single()
        assertEquals(1, dialog.shown)
        assertEquals(1, dialog.dismissed)
        assertTrue(harness.stoppedServices.isEmpty())
    }

    @Test
    fun downloadCancelListenerDestroysProcessAndCancelsViewJob() {
        val harness = Harness(applicationContext)
        val process = RecordingProcess()
        harness.operations.downloadProcess = process
        harness.operations.downloadResult = null

        harness.coordinator().openFile(file(), ExplorerOpenMode.DEFAULT)

        val dialog = harness.dialogs.single()
        assertNotNull(dialog.negativeListener)
        assertFalse(harness.launcher.job.isCancelled)
        dialog.negativeListener?.invoke()
        assertTrue(process.destroyed)
        assertTrue(harness.launcher.job.isCancelled)
    }

    @Test
    fun downloadCancellationDismissesDialogAndRethrows() {
        val harness = Harness(applicationContext)
        harness.operations.downloadError = CancellationException("cancelled")

        harness.coordinator().openFile(file(), ExplorerOpenMode.DEFAULT)

        assertTrue(harness.launcher.cancellation is CancellationException)
        assertEquals(1, harness.dialogs.single().dismissed)
        assertTrue(harness.launchedOpenIntents.isEmpty())
    }

    @Test
    fun downloadLaunchesBeforeShowingDialog() {
        val harness = Harness(applicationContext)
        harness.launcher.runImmediately = false
        harness.operations.downloadResult = null

        harness.coordinator().openFile(file(), ExplorerOpenMode.DEFAULT)

        assertEquals(listOf("launch", "show"), harness.events.take(2))
    }

    @Test
    fun streamSuccessShowsDialogBeforeLaunchAndOpensViewIntent() {
        val harness = Harness(applicationContext)
        harness.launcher.runImmediately = false
        val serveIntent = Intent("serve")
        val viewIntent = Intent("view")
        harness.operations.streamServeIntent = serveIntent
        harness.operations.streamIntent = viewIntent

        harness.coordinator().openFile(file("clip.mp4", "video/mp4"), ExplorerOpenMode.VIDEO)
        assertEquals(listOf("show", "launch"), harness.events.take(2))
        harness.launcher.runBlock()

        assertEquals(
            ExplorerLoadingDialogSpec(titleRes = R.string.loading),
            harness.specs.single(),
        )
        assertEquals(listOf(FileOpenCoordinator.OPEN_AS_VIDEO), harness.operations.streamOpenAs)
        assertEquals(listOf(viewIntent), harness.launchedStreamIntents)
        assertEquals(1, harness.dialogs.single().dismissed)
        assertTrue(harness.failedContexts.isEmpty())
        assertTrue(harness.stoppedServices.isEmpty())
    }

    @Test
    fun streamFailureShowsErrorAndStopsStartedService() {
        val harness = Harness(applicationContext)
        val serveIntent = Intent("serve")
        harness.operations.streamServeIntent = serveIntent
        harness.operations.streamIntent = null

        harness.coordinator().openFile(file("clip.mp4", "video/mp4"), ExplorerOpenMode.DEFAULT)

        assertEquals(listOf(applicationContext), harness.failedContexts)
        assertEquals(listOf(serveIntent), harness.stoppedServices)
        assertTrue(harness.launchedStreamIntents.isEmpty())
    }

    @Test
    fun streamNavigatedAwayStopsServiceWithoutLaunching() {
        val harness = Harness(applicationContext)
        harness.running = false
        val serveIntent = Intent("serve")
        harness.operations.streamServeIntent = serveIntent
        harness.operations.streamIntent = Intent("view")

        harness.coordinator().openFile(file("clip.mp4", "video/mp4"), ExplorerOpenMode.DEFAULT)

        assertEquals(listOf(serveIntent), harness.stoppedServices)
        assertTrue(harness.launchedStreamIntents.isEmpty())
        assertTrue(harness.failedContexts.isEmpty())
    }

    @Test
    fun streamCancellationStopsServiceAndDismissesDialog() {
        val harness = Harness(applicationContext)
        val serveIntent = Intent("serve")
        harness.operations.streamServeIntent = serveIntent
        harness.operations.streamError = CancellationException("cancelled")

        harness.coordinator().openFile(file("clip.mp4", "video/mp4"), ExplorerOpenMode.DEFAULT)

        assertTrue(harness.launcher.cancellation is CancellationException)
        assertEquals(listOf(serveIntent), harness.stoppedServices)
        assertEquals(1, harness.dialogs.single().dismissed)
        assertTrue(harness.launchedStreamIntents.isEmpty())
    }

    private class Harness(
        private val appContext: Context,
    ) {
        val events = mutableListOf<String>()
        val launcher = RecordingLauncher(events)
        val operations = FakeOperations()
        val specs = mutableListOf<ExplorerLoadingDialogSpec>()
        val dialogs = mutableListOf<RecordingDialog>()
        val launchedOpenIntents = mutableListOf<Pair<Context, Intent>>()
        val launchedStreamIntents = mutableListOf<Intent>()
        val failedContexts = mutableListOf<Context>()
        val stoppedServices = mutableListOf<Intent>()
        var context: Context? = appContext
        var remote: RemoteItem? = RemoteItem("drive", "drive")
        var rclone: Rclone? = Rclone(appContext)
        var running = true

        fun coordinator(): ExplorerFileOpenCoordinator =
            ExplorerFileOpenCoordinator(
                contextProvider = { context },
                remoteProvider = { remote },
                rcloneProvider = { rclone },
                isRunningProvider = { running },
                launchInViewScope = launcher,
                createLoadingDialog = { spec ->
                    specs += spec
                    RecordingDialog(events).also { dialogs += it }
                },
                launchOpenIntent = { ctx, intent -> launchedOpenIntents += ctx to intent },
                launchStreamIntent = { intent -> launchedStreamIntents += intent },
                showStreamingFailed = { ctx -> failedContexts += ctx },
                stopStreamingService = { _, intent -> stoppedServices += intent },
                operations = operations,
            )
    }

    private class RecordingLauncher(
        private val events: MutableList<String>,
    ) : (suspend () -> Unit) -> Job {
        val job = Job()
        val blocks = mutableListOf<suspend () -> Unit>()
        var runImmediately = true
        var cancellation: CancellationException? = null

        override fun invoke(block: suspend () -> Unit): Job {
            events += "launch"
            blocks += block
            if (runImmediately) {
                try {
                    runBlocking { block() }
                } catch (e: CancellationException) {
                    cancellation = e
                }
            }
            return job
        }

        fun runBlock() {
            runBlocking {
                try {
                    blocks.last()()
                } catch (e: CancellationException) {
                    cancellation = e
                }
            }
        }
    }

    private class RecordingDialog(
        private val events: MutableList<String>,
    ) : ExplorerLoadingDialogHandle {
        var negativeListener: (() -> Unit)? = null
        var shown = 0
        var dismissed = 0

        override fun setNegativeListener(action: () -> Unit) {
            negativeListener = action
        }

        override fun show() {
            shown++
            events += "show"
        }

        override fun dismiss() {
            dismissed++
            events += "dismiss"
        }
    }

    private data class DownloadCall(
        val environment: ExplorerFileOpenEnvironment,
        val fileItem: FileItem,
    )

    private data class OpenIntentCall(
        val environment: ExplorerFileOpenEnvironment,
        val file: File,
        val mimeType: String,
        val openAs: Int,
    )

    private class FakeOperations : ExplorerFileOpenOperations {
        val downloadCalls = mutableListOf<DownloadCall>()
        val openIntentCalls = mutableListOf<OpenIntentCall>()
        val streamOpenAs = mutableListOf<Int>()
        var downloadProcess: Process? = null
        var downloadResult: File? = null
        var downloadError: Throwable? = null
        var openIntentResult: Intent? = null
        var streamServeIntent: Intent? = null
        var streamIntent: Intent? = null
        var streamError: Throwable? = null

        override suspend fun downloadToCache(
            environment: ExplorerFileOpenEnvironment,
            fileItem: FileItem,
            onProcess: (Process?) -> Unit,
            isCancelled: () -> Boolean,
        ): File? {
            downloadCalls += DownloadCall(environment, fileItem)
            onProcess(downloadProcess)
            downloadError?.let { throw it }
            return downloadResult
        }

        override fun createOpenIntent(
            environment: ExplorerFileOpenEnvironment,
            file: File,
            mimeType: String,
            openAs: Int,
        ): Intent {
            openIntentCalls += OpenIntentCall(environment, file, mimeType, openAs)
            return openIntentResult ?: Intent(Intent.ACTION_VIEW)
        }

        override suspend fun startStream(
            environment: ExplorerFileOpenEnvironment,
            fileItem: FileItem,
            openAs: Int,
            onServeIntent: (Intent) -> Unit,
        ): Intent? {
            streamOpenAs += openAs
            streamServeIntent?.let(onServeIntent)
            streamError?.let { throw it }
            return streamIntent
        }
    }

    private class RecordingProcess : Process() {
        var destroyed = false

        override fun destroy() {
            destroyed = true
        }

        override fun exitValue(): Int = 0

        override fun waitFor(): Int = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
