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
import java.io.File

internal data class ShareCopyOperations(
    val cancelInFlightUpload: () -> Unit,
    val onCopyFailed: (ShareFailure, String?) -> Unit,
    val onStagingProgress: (ShareStagingProgress) -> Unit = {},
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
        var copyResult: ShareCopyResult? = null
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val currentJob = currentCoroutineContext()[Job]
                try {
                    val result =
                        withContext(ioDispatcher) {
                            val stagedResult =
                                stager.copyToCache(uris) { progress ->
                                    if (copyJob === currentJob) {
                                        operations.onStagingProgress(progress)
                                    }
                                }
                            // Publish before returning across the dispatcher boundary so a
                            // cancellation delivered at that boundary can still clean these files.
                            copyResult = stagedResult
                            currentCoroutineContext().ensureActive()
                            stagedResult
                        }
                    currentCoroutineContext().ensureActive()
                    if (copyJob !== currentJob) {
                        discardOwned(result.files)
                        copyResult = null
                        return@launch
                    }
                    if (!result.success) {
                        copyResult = null
                        handleCopyFailure(
                            failure = result.failure ?: ShareFailure.CopyFailed,
                            failedFileName = result.failedFileName,
                        )
                        return@launch
                    }
                    // Ownership transfers to the session only for the active copy job.
                    session.acceptCopiedFiles(result.files)
                    copyResult = null
                } catch (e: CancellationException) {
                    // The stager cleans files it created on cancellation. If the copy had
                    // already returned, clean only this job's result and never the current
                    // session or a newer copy's staged files.
                    copyResult?.let { result -> discardOwned(result.files) }
                    copyResult = null
                    throw e
                } finally {
                    if (copyJob === currentJob) copyJob = null
                }
            }
        copyJob = job
        job.start()
    }

    fun cancel() {
        copyJob?.cancel()
        copyJob = null
    }

    private fun discardOwned(files: List<StagedShareFile>) {
        files.forEach { staged -> stagedFiles.discard(File(staged.path)) }
    }

    private fun handleCopyFailure(
        failure: ShareFailure,
        failedFileName: String?,
    ) {
        session.clearPendingUpload()
        operations.cancelInFlightUpload()
        session.clearUploads()
        stagedFiles.discardUnqueued()
        session.isDataReady = true
        copyJob = null
        operations.onCopyFailed(failure, failedFileName)
    }
}
