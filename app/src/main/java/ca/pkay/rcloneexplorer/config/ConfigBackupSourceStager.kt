package ca.pkay.rcloneexplorer.config

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

internal class ConfigBackupSourceStager(
    private val contentResolver: ContentResolver,
    private val cacheDir: File,
) {
    suspend fun stage(uri: Uri): File {
        currentCoroutineContext().ensureActive()
        val source = File.createTempFile("rclone-backup-source-", ".tmp", cacheDir)
        var staged = false
        try {
            val input =
                ConfigFileCoordinator.openInterruptibleIo {
                    contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open configuration source")
                }
            input.use { stream ->
                ConfigFileCoordinator.copyStreamCancellable(stream, source)
            }
            staged = true
        } finally {
            if (!staged) {
                source.delete()
            }
        }
        return source
    }
}
