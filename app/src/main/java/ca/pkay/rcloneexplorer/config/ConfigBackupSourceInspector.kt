package ca.pkay.rcloneexplorer.config

import android.content.ContentResolver
import android.net.Uri
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import java.io.File

internal object ConfigBackupSourceInspector {
    @Suppress("TooGenericExceptionCaught")
    fun zipHintOrSuffix(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Boolean {
        val zipSuffix = hasZipSuffix(uri)
        return try {
            hasZipHint(contentResolver, uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            FLog.w(TAG, "Unable to query MIME type; using URI hint", e)
            zipSuffix
        }
    }

    private fun hasZipHint(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Boolean {
        val mimeType = contentResolver.getType(uri)?.lowercase().orEmpty()
        return mimeType.contains("zip") || hasZipSuffix(uri)
    }

    fun hasZipSuffix(uri: Uri): Boolean = uri.lastPathSegment?.endsWith(".zip", ignoreCase = true) == true

    suspend fun hasZipMagic(source: File): Boolean {
        val header = ByteArray(4)
        val count =
            source.inputStream().use { input ->
                ConfigFileCoordinator.runInterruptibleIo { input.read(header) }
            }
        return count >= 4 && isZipMagic(header)
    }

    fun isZipMagic(header: ByteArray): Boolean =
        header[0] == 'P'.code.toByte() &&
            header[1] == 'K'.code.toByte() &&
            isZipSignature(header[2].toInt(), header[3].toInt())

    fun isZipSignature(
        third: Int,
        fourth: Int,
    ): Boolean =
        (third == 3 && fourth == 4) ||
            (third == 5 && fourth == 6) ||
            (third == 7 && fourth == 8)

    private const val TAG = "ConfigBackupManager"
}
