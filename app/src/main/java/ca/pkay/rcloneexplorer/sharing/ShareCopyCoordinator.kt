package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ShareCopyOperations(
    val cancelInFlightUpload: () -> Unit,
    val onCopyFailed: () -> Unit,
)

/** Runs the shared-file copy pipeline and applies its success/failure state transitions. */
internal class ShareCopyCoordinator(
    private val scope: CoroutineScope,
    private val session: SharingSession,
    private val stagedFiles: StagedFileRegistry,
    private val stager: ShareFileStager,
    private val operations: ShareCopyOperations,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var copyJob: Job? = null

    fun copyUris(uris: List<Uri>) {
        copyJob?.cancel()
        copyJob = null
        session.prepareForCopy()
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = withContext(ioDispatcher) { stager.copyToCache(uris) }
                    currentCoroutineContext().ensureActive()
                    if (!result.success) {
                        handleCopyFailure()
                        return@launch
                    }
                    session.acceptCopiedFiles(result.files)
                } catch (e: CancellationException) {
                    stagedFiles.discardUnqueued()
                    throw e
                } finally {
                    if (copyJob === currentCoroutineContext()[Job]) copyJob = null
                }
            }
        copyJob = job
        job.start()
    }

    fun cancel() {
        copyJob?.cancel()
        copyJob = null
    }

    private fun handleCopyFailure() {
        session.clearPendingUpload()
        operations.cancelInFlightUpload()
        session.clearUploads()
        stagedFiles.discardUnqueued()
        session.isDataReady = true
        copyJob = null
        operations.onCopyFailed()
    }
}
