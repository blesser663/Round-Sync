package ca.pkay.rcloneexplorer.sharing

import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SharingUploadCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val remote = RemoteItem("drive", "local")

    private data class EnqueuedUpload(
        val remote: RemoteItem,
        val file: String,
        val targetPath: String,
        val uploadName: String,
        val startAtRoot: Boolean,
    )

    private lateinit var storage: RecordingShareStorage
    private lateinit var registry: StagedFileRegistry
    private lateinit var session: SharingSession
    private lateinit var progress: FakeUploadProgressPresenter

    @Before
    fun setUp() {
        storage = RecordingShareStorage(tempFolder.newFolder("upload-staging"))
        registry = StagedFileRegistry(storage)
        session = SharingSession()
        progress = FakeUploadProgressPresenter()
    }

    private fun stageFile(
        name: String,
        content: String = "data",
    ): File {
        val file = storage.createStagingFileForTest(name, content)
        registry.track(file)
        session.acceptCopiedFiles(listOf(StagedShareFile(file.absolutePath, name)))
        return file
    }

    private data class CoordinatorOptions(
        val canDeliver: () -> Boolean = { true },
        val cancelCopyJob: () -> Unit = {},
        val onFinish: () -> Unit = {},
        val onQueueError: (Exception) -> Unit = {},
        val onUploadStarted: () -> Unit = {},
        val onQueueFailed: () -> Unit = {},
        val onCancelled: () -> Unit = {},
        val shouldFailBeforeSideEffect: (String) -> Boolean = { false },
        val cancelBeforeSideEffect: (String) -> Boolean = { false },
        val shouldFailAfterSideEffect: (String) -> Boolean = { false },
        val onEnqueued: (String) -> Unit = {},
    )

    private fun coordinator(
        scope: kotlinx.coroutines.CoroutineScope,
        enqueued: MutableList<EnqueuedUpload>,
        options: CoordinatorOptions = CoordinatorOptions(),
    ): SharingUploadCoordinator =
        SharingUploadCoordinator(
            scope = scope,
            session = session,
            stagedFiles = registry,
            progress = progress,
            operations =
                ShareUploadOperations(
                    enqueuer = { targetRemote, file, targetPath, uploadName, startAtRoot, onEnqueueSideEffect ->
                        enqueued.add(
                            EnqueuedUpload(targetRemote, file, targetPath, uploadName, startAtRoot),
                        )
                        if (options.shouldFailBeforeSideEffect(file)) {
                            error("queue failed before side effect")
                        }
                        if (options.cancelBeforeSideEffect(file)) {
                            progress.lastCancel?.invoke()
                            throw CancellationException("cancelled before side effect")
                        }
                        onEnqueueSideEffect()
                        options.onEnqueued(file)
                        if (options.shouldFailAfterSideEffect(file)) {
                            error("queue failed after side effect")
                        }
                    },
                    canDeliver = options.canDeliver,
                    isHostDead = { false },
                    cancelCopyJob = options.cancelCopyJob,
                    onFinish = options.onFinish,
                    onQueueError = options.onQueueError,
                    onUploadStarted = options.onUploadStarted,
                    onQueueFailed = options.onQueueFailed,
                    onCancelled = options.onCancelled,
                ),
        )

    @Test
    fun queuesClaimedFilesThenClearsPendingDestinationAndFinishes() =
        runTest {
            val file = stageFile("photo.jpg")
            val enqueued = mutableListOf<EnqueuedUpload>()
            var finished = 0
            var started = 0
            val uploadCoordinator =
                coordinator(
                    this,
                    enqueued,
                    CoordinatorOptions(
                        onFinish = { finished++ },
                        onUploadStarted = { started++ },
                    ),
                )

            uploadCoordinator.selectDestination(remote, "/photos", true)
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(remote, enqueued.single().remote)
            assertEquals(file.absolutePath, enqueued.single().file)
            assertEquals("/photos", enqueued.single().targetPath)
            assertEquals("photo.jpg", enqueued.single().uploadName)
            assertTrue(enqueued.single().startAtRoot)
            assertEquals(1, finished)
            assertEquals(1, started)
            assertNull(session.pendingUploadRemote)
            assertNull(session.pendingUploadPath)
            assertEquals(1, progress.handles.single().showCount)
            assertEquals(1, progress.handles.single().dismissCount)

            registry.discardUnqueued()
            assertTrue(file.exists())
        }

    @Test
    fun queueFailureBeforeSideEffectReleasesClaimAndDiscardsFailedStagedFile() =
        runTest {
            val first = stageFile("first.txt")
            val second = stageFile("second.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            val errors = mutableListOf<Exception>()
            var finished = 0
            var queueFailed = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            onFinish = { finished++ },
                            onQueueError = { errors.add(it) },
                            onQueueFailed = { queueFailed++ },
                            shouldFailBeforeSideEffect = { it == second.absolutePath },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/dest", false)
            runCurrent()

            assertEquals(2, enqueued.size)
            assertEquals(1, errors.size)
            assertEquals(0, finished)
            assertEquals(1, queueFailed)
            assertTrue(first.exists())
            assertFalse(second.exists())
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
        }

    @Test
    fun queueFailureAfterEnqueueSideEffectKeepsClaimedFile() =
        runTest {
            val first = stageFile("first.txt")
            val second = stageFile("second.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            val errors = mutableListOf<Exception>()
            var finished = 0
            var queueFailed = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            onFinish = { finished++ },
                            onQueueError = { errors.add(it) },
                            onQueueFailed = { queueFailed++ },
                            shouldFailAfterSideEffect = { it == second.absolutePath },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/dest", false)
            runCurrent()

            assertEquals(2, enqueued.size)
            assertEquals(1, errors.size)
            assertEquals(0, finished)
            assertEquals(1, queueFailed)
            assertTrue(first.exists())
            assertTrue("A worker may own the file after the enqueue side effect", second.exists())
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
        }

    @Test
    fun deferredResumeQueuesOnlyAfterLifecycleCanDeliver() =
        runTest {
            stageFile("deferred.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            var canDeliver = false
            var finished = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            canDeliver = { canDeliver },
                            onFinish = { finished++ },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", false)
            runCurrent()
            assertTrue(enqueued.isEmpty())
            assertEquals(0, finished)
            assertEquals(remote, session.pendingUploadRemote)
            assertEquals("/folder", session.pendingUploadPath)
            assertTrue("Deferred upload should not create a progress handle yet", progress.handles.isEmpty())

            canDeliver = true
            uploadCoordinator.resumePendingIfRequested()
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(1, finished)
            assertNull(session.pendingUploadRemote)
            val handle = progress.handles.single()
            assertEquals(1, handle.showCount)
            assertEquals(1, handle.dismissCount)
        }

    @Test
    fun duplicateResumeRequestsDoNotEnqueueTwice() =
        runTest {
            stageFile("resume.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            var canDeliver = false
            var finished = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            canDeliver = { canDeliver },
                            onFinish = { finished++ },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", false)
            runCurrent()
            assertTrue(enqueued.isEmpty())

            canDeliver = true
            uploadCoordinator.resumePendingIfRequested()
            uploadCoordinator.resumePendingIfRequested()
            uploadCoordinator.resumePendingIfAllowed()
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(1, finished)
        }

    @Test
    fun cancelPendingUploadCancelsCopyDiscardsStagedFilesAndDismissesDialog() =
        runTest {
            val file = stageFile("cancel.txt")
            session.isDataReady = false
            val enqueued = mutableListOf<EnqueuedUpload>()
            var cancelCopyCalls = 0
            var finished = 0
            var cancelled = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            cancelCopyJob = { cancelCopyCalls++ },
                            onFinish = { finished++ },
                            onCancelled = { cancelled++ },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", true)
            runCurrent()
            assertEquals(1, progress.handles.single().showCount)

            progress.lastCancel!!.invoke()
            runCurrent()

            assertEquals(1, cancelCopyCalls)
            assertEquals(0, finished)
            assertEquals(1, cancelled)
            assertFalse(file.exists())
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
            assertNull(session.pendingUploadPath)
            assertEquals(1, progress.dismissActiveCount)
            assertEquals(1, progress.handles.single().showCount)
            assertEquals(1, progress.handles.single().dismissCount)
            uploadCoordinator.resumePendingIfRequested()
            runCurrent()
            assertTrue(enqueued.isEmpty())
        }

    @Test
    fun cancellationDuringSynchronousQueueingStopsLaterEnqueueAndDismissesOnce() =
        runTest {
            val first = stageFile("first.txt")
            val second = stageFile("second.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            var cancelCopyCalls = 0
            var finished = 0
            var queueFailed = 0
            var cancelled = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            cancelCopyJob = { cancelCopyCalls++ },
                            onFinish = { finished++ },
                            onQueueFailed = { queueFailed++ },
                            onCancelled = { cancelled++ },
                            onEnqueued = { progress.lastCancel?.invoke() },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", true)
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(1, cancelCopyCalls)
            assertEquals(0, finished)
            assertEquals(0, queueFailed)
            assertEquals(1, cancelled)
            assertTrue(first.exists())
            assertFalse(second.exists())
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
            assertEquals(1, progress.dismissActiveCount)
            assertEquals(1, progress.handles.single().dismissCount)
        }

    @Test
    fun emptyQueueFailsWithQueueErrorInsteadOfFinishing() =
        runTest {
            session.isDataReady = true
            val enqueued = mutableListOf<EnqueuedUpload>()
            var finished = 0
            var queueFailed = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            onFinish = { finished++ },
                            onQueueFailed = { queueFailed++ },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", false)
            runCurrent()

            assertTrue(enqueued.isEmpty())
            assertEquals(0, finished)
            assertEquals(1, queueFailed)
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
            assertNull(session.pendingUploadPath)
            assertEquals(1, progress.handles.single().showCount)
            assertEquals(1, progress.handles.single().dismissCount)
        }

    @Test
    fun cancellationBeforeEnqueueSideEffectDiscardsClaimedFileWithoutRetracking() =
        runTest {
            val file = stageFile("cancel-before-side-effect.txt")
            val enqueued = mutableListOf<EnqueuedUpload>()
            var cancelCopyCalls = 0
            var finished = 0
            var queueFailed = 0
            var cancelled = 0
            val uploadCoordinator =
                coordinator(
                    scope = this,
                    enqueued = enqueued,
                    options =
                        CoordinatorOptions(
                            cancelCopyJob = { cancelCopyCalls++ },
                            onFinish = { finished++ },
                            onQueueFailed = { queueFailed++ },
                            onCancelled = { cancelled++ },
                            cancelBeforeSideEffect = { it == file.absolutePath },
                        ),
                )

            uploadCoordinator.selectDestination(remote, "/folder", true)
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(1, cancelCopyCalls)
            assertEquals(0, finished)
            assertEquals(0, queueFailed)
            assertEquals(1, cancelled)
            assertFalse("Claimed file must be discarded on pre-enqueue cancellation", file.exists())
            assertTrue(storage.active.isEmpty())
            assertTrue(session.uploadList.isEmpty())
            assertTrue(session.isDataReady)
            assertNull(session.pendingUploadRemote)
            assertEquals(1, progress.dismissActiveCount)
            assertEquals(1, progress.handles.single().dismissCount)

            registry.discardUnqueued()
            assertFalse(file.exists())
            assertTrue(storage.active.isEmpty())
        }

    @Test
    fun uploadWaitsForInFlightCopyBeforeQueueingAndFinishing() =
        runTest {
            val enqueued = mutableListOf<EnqueuedUpload>()
            var finished = 0
            session.isDataReady = false
            val uploadCoordinator = coordinator(this, enqueued, CoordinatorOptions(onFinish = { finished++ }))

            uploadCoordinator.selectDestination(remote, "/folder", false)
            runCurrent()

            assertTrue(enqueued.isEmpty())
            assertEquals(1, progress.handles.single().showCount)
            assertEquals(remote, session.pendingUploadRemote)

            val file = stageFile("late.txt")
            advanceTimeBy(100)
            runCurrent()

            assertEquals(1, enqueued.size)
            assertEquals(file.absolutePath, enqueued.single().file)
            assertEquals(1, finished)
            assertEquals(1, progress.handles.single().dismissCount)
            assertNull(session.pendingUploadRemote)
        }
}
