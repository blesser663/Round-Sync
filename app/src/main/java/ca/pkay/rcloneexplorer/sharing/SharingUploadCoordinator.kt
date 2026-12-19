package ca.pkay.rcloneexplorer.sharing

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.File

internal fun interface ShareUploadEnqueuer {
    fun enqueue(
        remote: RemoteItem,
        file: String,
        targetPath: String,
        uploadName: String,
        startAtRoot: Boolean,
    )
}

internal data class ShareUploadOperations(
    val enqueuer: ShareUploadEnqueuer,
    val canDeliver: () -> Boolean,
    val isHostDead: () -> Boolean,
    val cancelCopyJob: () -> Unit,
    val onFinish: () -> Unit,
    val onQueueError: (Exception) -> Unit = { FLog.e(TAG, "Unable to queue shared upload", it) },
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
    }

    private fun resumePending() {
        val remote = session.pendingUploadRemote
        val path = session.pendingUploadPath
        if (remote != null && path != null) {
            startUpload(remote, path, session.pendingUploadRootMode)
        } else {
            progress.dismissActive()
        }
    }

    private fun startUpload(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ) {
        uploadJob?.cancel()
        val progressHandle = progress.obtain(onCancel = { cancelPendingUpload() })
        uploadJob =
            scope.launch {
                yield()
                if (operations.isHostDead()) return@launch
                if (!operations.canDeliver()) {
                    uploadJob = null
                    pendingUploadResume = true
                    return@launch
                }
                progressHandle.show()
                try {
                    while (!session.isDataReady) {
                        delay(WAIT_POLL_MILLIS)
                    }
                    val queueFailed = queueUploads(remote, targetPath, startAtRoot)
                    session.clearPendingUpload()
                    uploadJob = null
                    if (queueFailed) {
                        session.clearUploads()
                        session.isDataReady = true
                        stagedFiles.discardUnqueued()
                    }
                    operations.onFinish()
                } finally {
                    progressHandle.dismiss()
                }
            }
    }

    private fun queueUploads(
        remote: RemoteItem,
        targetPath: String,
        startAtRoot: Boolean,
    ): Boolean =
        session.buildUploadQueue().any { (uploadFile, uploadName) ->
            !queueSingle(remote, targetPath, startAtRoot, uploadFile, uploadName)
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
        return try {
            operations.enqueuer.enqueue(remote, uploadFile, targetPath, uploadName, startAtRoot)
            true
        } catch (e: Exception) {
            stagedFiles.track(File(uploadFile))
            operations.onQueueError(e)
            false
        }
    }

    companion object {
        private const val WAIT_POLL_MILLIS = 100L
        private const val TAG = "SharingActivity"
    }
}
