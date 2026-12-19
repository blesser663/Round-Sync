package ca.pkay.rcloneexplorer.sharing

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.File

private const val TAG = "SharingActivity"

internal fun interface ShareUploadEnqueuer {
    @Suppress("LongParameterList")
    fun enqueue(
        remote: RemoteItem,
        file: String,
        targetPath: String,
        uploadName: String,
        startAtRoot: Boolean,
        onEnqueueSideEffect: () -> Unit,
    )
}

internal data class ShareUploadOperations(
    val enqueuer: ShareUploadEnqueuer,
    val canDeliver: () -> Boolean,
    val isHostDead: () -> Boolean,
    val cancelCopyJob: () -> Unit,
    val onFinish: () -> Unit,
    val onQueueError: (Exception) -> Unit = { FLog.e(TAG, "Unable to queue shared upload", it) },
    val onUploadStarted: () -> Unit = {},
    val onQueueFailed: () -> Unit = {},
    val onCancelled: () -> Unit = {},
)

/** Owns destination selection, deferred resume, queueing and cancellation of shared uploads. */
internal class SharingUploadCoordinator(
    private val scope: CoroutineScope,
    private val session: SharingSession,
    private val stagedFiles: StagedFileRegistry,
    private val progress: ShareUploadProgressPresenter,
    private val operations: ShareUploadOperations,
) {
    private var uploadJob: Job? = null
    private var pendingUploadResume = false

    fun selectDestination(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ) {
        uploadJob?.cancel()
        uploadJob = null
        val targetPath = path ?: return
        session.setPendingUpload(remote, targetPath, startAtRoot)
        startUpload(remote, targetPath, startAtRoot)
    }

    fun resumePendingIfAllowed() {
        if (!operations.canDeliver()) {
            pendingUploadResume = true
            return
        }
        pendingUploadResume = false
        resumePending()
    }

    fun resumePendingIfRequested() {
        if (pendingUploadResume) resumePendingIfAllowed()
    }

    fun clearPendingResume() {
        pendingUploadResume = false
    }

    fun cancelJobAndPendingState() {
        uploadJob?.cancel()
        uploadJob = null
        session.clearPendingUpload()
        pendingUploadResume = false
    }

    fun cancelPendingUpload() {
        operations.cancelCopyJob()
        cancelJobAndPendingState()
        stagedFiles.discardUnqueued()
        session.clearUploads()
        session.isDataReady = true
        progress.dismissActive()
        operations.onCancelled()
    }

    private fun resumePending() {
        val remote = session.pendingUploadRemote
        val path = session.pendingUploadPath
        if (remote != null && path != null) {
            if (uploadJob?.isActive == true) return
            startUpload(remote, path, session.pendingUploadRootMode)
        } else {
            progress.dismissActive()
        }
    }

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private fun startUpload(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ) {
        if (uploadJob?.isActive == true) return
        val job =
            scope.launch {
                val currentJob = currentCoroutineContext()[Job]
                var progressHandle: ShareUploadProgress? = null
                try {
                    yield()
                    if (operations.isHostDead()) return@launch
                    if (!operations.canDeliver()) {
                        if (uploadJob === currentJob) uploadJob = null
                        pendingUploadResume = true
                        return@launch
                    }
                    val handle = progress.obtain(onCancel = { cancelPendingUpload() })
                    progressHandle = handle
                    handle.show()
                    operations.onUploadStarted()
                    while (!session.isDataReady) {
                        currentCoroutineContext().ensureActive()
                        delay(WAIT_POLL_MILLIS)
                    }
                    val queueFailed = queueUploads(remote, targetPath, startAtRoot)
                    currentCoroutineContext().ensureActive()
                    if (uploadJob !== currentJob) return@launch
                    session.clearPendingUpload()
                    uploadJob = null
                    if (queueFailed) {
                        session.clearUploads()
                        session.isDataReady = true
                        stagedFiles.discardUnqueued()
                        operations.onQueueFailed()
                    } else {
                        operations.onFinish()
                    }
                } finally {
                    progressHandle?.dismiss()
                }
            }
        uploadJob = job
    }

    private suspend fun queueUploads(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ): Boolean {
        val queuedFiles = session.buildUploadQueue()
        if (queuedFiles.isEmpty()) {
            FLog.w(TAG, "Refusing to finish shared upload with no staged files")
            return true
        }
        var failed = false
        for ((uploadFile, uploadName) in queuedFiles) {
            currentCoroutineContext().ensureActive()
            if (!queueSingle(remote, targetPath, startAtRoot, uploadFile, uploadName)) {
                failed = true
                break
            }
            currentCoroutineContext().ensureActive()
        }
        return failed
    }

    @Suppress("TooGenericExceptionCaught")
    private fun queueSingle(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
        uploadFile: String,
        uploadName: String,
    ): Boolean {
        // Claim before enqueueing so finish/cancel/destroy cannot delete a
        // staged file that a worker now owns.
        if (!stagedFiles.claim(uploadFile)) return false
        var enqueueStarted = false
        return try {
            operations.enqueuer.enqueue(remote, uploadFile, targetPath, uploadName, startAtRoot) {
                enqueueStarted = true
            }
            true
        } catch (e: CancellationException) {
            if (!enqueueStarted) stagedFiles.discard(File(uploadFile))
            throw e
        } catch (e: Exception) {
            // Before the enqueuer reaches its side effect, this session still owns
            // the file and may discard it. After that point a worker may reference
            // it even when enqueueing throws, so keep the claim and never delete it.
            if (!enqueueStarted) stagedFiles.track(File(uploadFile))
            operations.onQueueError(e)
            false
        }
    }

    companion object {
        private const val WAIT_POLL_MILLIS = 100L
    }
}
