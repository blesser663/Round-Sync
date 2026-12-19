package ca.pkay.rcloneexplorer.sharing

import android.net.Uri
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SharedUploadStaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

internal data class StagedShareFile(
    val path: String,
    val name: String,
)

internal data class ShareCopyResult(
    val success: Boolean,
    val files: List<StagedShareFile>,
    val failure: ShareFailure? = null,
    val failedFileName: String? = null,
)

internal class ShareFileStager(
    private val source: ShareContentSource,
    private val storage: ShareStagingStorage,
    private val ledger: ShareStagedFileLedger,
) {
    @Suppress("TooGenericExceptionCaught", "LongMethod")
    suspend fun copyToCache(
        uris: List<Uri>,
        onProgress: (ShareStagingProgress) -> Unit = {},
    ): ShareCopyResult {
        val stagedFiles = ArrayList<File>()
        val staged = ArrayList<StagedShareFile>()
        var prepared = 0
        var activeName: String? = null
        report(onProgress, uris.size, prepared, null, active = true)
        return try {
            val requested = resolveRequestedFiles(uris)
            val destinationNames =
                requested.map { (_, displayName) ->
                    SharedUploadStaging.sanitizeDisplayName(displayName)
                }
            // Reject a whole batch atomically when two inputs would target the same
            // remote file name; otherwise the final content would depend on queue order.
            if (destinationNames.size != destinationNames.toSet().size) {
                FLog.w(TAG, "Rejecting shared upload batch with colliding destination names")
                report(onProgress, uris.size, prepared, null, active = false)
                return ShareCopyResult(false, emptyList(), ShareFailure.DuplicateNames)
            }
            for (index in requested.indices) {
                currentCoroutineContext().ensureActive()
                activeName = destinationNames[index]
                report(onProgress, uris.size, prepared, activeName, active = true)
                copyEntry(
                    uri = requested[index].first,
                    destinationName = destinationNames[index],
                    stagedFiles = stagedFiles,
                    staged = staged,
                )
                prepared++
                report(onProgress, uris.size, prepared, null, active = true)
            }
            report(onProgress, uris.size, prepared, null, active = false)
            ShareCopyResult(true, staged)
        } catch (e: CancellationException) {
            cleanup(stagedFiles)
            report(onProgress, uris.size, prepared, activeName, active = false)
            throw e
        } catch (e: SecurityException) {
            FLog.e(TAG, "Copy permission error: ", e)
            cleanup(stagedFiles)
            report(onProgress, uris.size, prepared, activeName, active = false)
            ShareCopyResult(false, emptyList(), ShareFailure.PermissionLost, activeName)
        } catch (e: Exception) {
            FLog.e(TAG, "Copy error: ", e)
            cleanup(stagedFiles)
            report(onProgress, uris.size, prepared, activeName, active = false)
            ShareCopyResult(false, emptyList(), ShareFailure.CopyFailed, activeName)
        }
    }

    private fun report(
        onProgress: (ShareStagingProgress) -> Unit,
        total: Int,
        prepared: Int,
        currentName: String?,
        active: Boolean,
    ) {
        onProgress(
            ShareStagingProgress(
                totalFiles = total,
                preparedFiles = prepared,
                currentFileName = currentName,
                active = active,
            ),
        )
    }

    private suspend fun resolveRequestedFiles(uris: List<Uri>): List<Pair<Uri, String>> {
        val requested = ArrayList<Pair<Uri, String>>(uris.size)
        for (uri in uris) {
            currentCoroutineContext().ensureActive()
            val displayName = source.resolveDisplayName(uri) ?: throw IOException("Unable to resolve shared file")
            requested.add(uri to displayName)
        }
        return requested
    }

    private suspend fun copyEntry(
        uri: Uri,
        destinationName: String,
        stagedFiles: MutableList<File>,
        staged: MutableList<StagedShareFile>,
    ) {
        currentCoroutineContext().ensureActive()
        val outFile = storage.createStagingFile(destinationName)
        if (outFile == null) {
            FLog.w(TAG, "Unable to create shared upload staging file")
            throw IOException("Unable to create staging file")
        }
        ledger.track(outFile)
        stagedFiles.add(outFile)
        if (!copyUriToFile(uri, outFile)) {
            throw IOException("Unable to copy shared file")
        }
        currentCoroutineContext().ensureActive()
        staged.add(StagedShareFile(outFile.absolutePath, destinationName))
    }

    private fun cleanup(files: List<File>) {
        files.forEach(ledger::discard)
    }

    private suspend fun copyUriToFile(
        uri: Uri,
        outFile: File,
    ): Boolean =
        try {
            val input = source.openInputStream(uri) ?: return false
            input.use { stream ->
                writeCacheFile(stream, outFile)
            }
            true
        } catch (e: IOException) {
            FLog.e(TAG, "Copy error: ", e)
            false
        }

    private suspend fun writeCacheFile(
        input: InputStream,
        outFile: File,
    ) {
        currentCoroutineContext().ensureActive()
        FileOutputStream(outFile).use { output ->
            val buf = ByteArray(BUFFER_SIZE)
            var len = input.read(buf)
            while (len > 0) {
                currentCoroutineContext().ensureActive()
                output.write(buf, 0, len)
                len = input.read(buf)
            }
            output.flush()
        }
    }

    companion object {
        private const val TAG = "SharingActivity"
        private const val BUFFER_SIZE = 4096
    }
}
