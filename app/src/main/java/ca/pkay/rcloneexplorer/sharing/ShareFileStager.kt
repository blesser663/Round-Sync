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
)

internal class ShareFileStager(
    private val source: ShareContentSource,
    private val storage: ShareStagingStorage,
    private val ledger: ShareStagedFileLedger,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend fun copyToCache(uris: List<Uri>): ShareCopyResult {
        val stagedFiles = ArrayList<File>()
        val staged = ArrayList<StagedShareFile>()
        return try {
            copyBatch(uris, stagedFiles, staged)
        } catch (e: CancellationException) {
            cleanup(stagedFiles)
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Copy error: ", e)
            cleanup(stagedFiles)
            ShareCopyResult(false, emptyList())
        }
    }

    private suspend fun copyBatch(
        uris: List<Uri>,
        stagedFiles: MutableList<File>,
        staged: MutableList<StagedShareFile>,
    ): ShareCopyResult {
        val requested = resolveRequestedFiles(uris)
        val destinationNames =
            requested.map { (_, displayName) ->
                SharedUploadStaging.sanitizeDisplayName(displayName)
            }
        // Reject a whole batch atomically when two inputs would target the same
        // remote file name; otherwise the final content would depend on queue order.
        if (destinationNames.size != destinationNames.toSet().size) {
            FLog.w(TAG, "Rejecting shared upload batch with colliding destination names")
            return ShareCopyResult(false, emptyList())
        }
        for (index in requested.indices) {
            copyEntry(
                uri = requested[index].first,
                destinationName = destinationNames[index],
                stagedFiles = stagedFiles,
                staged = staged,
            )
        }
        return ShareCopyResult(true, staged)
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
        } catch (e: SecurityException) {
            FLog.e(TAG, "Copy permission error: ", e)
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
