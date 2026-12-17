package ca.pkay.rcloneexplorer.file

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartForegroundService
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.ServerSocket

/**
 * Performs the IO-heavy parts of downloading and streaming files for the explorer.
 * UI concerns such as dialogs and activity launching stay in the fragment.
 */
internal class FileOpenCoordinator(
    context: Context,
    private val rclone: Rclone,
) {
    private val context = context.applicationContext

    suspend fun downloadToCache(
        remote: RemoteItem,
        fileItem: FileItem,
        onProcess: (Process?) -> Unit,
        isCancelled: () -> Boolean,
    ): File? =
        withContext(Dispatchers.IO) {
            val extCacheDirs = ContextCompat.getExternalCacheDirs(context)
            if (extCacheDirs == null || extCacheDirs.isEmpty()) {
                return@withContext null
            }
            val saveLocation = extCacheDirs[0].absolutePath
            val location = "$saveLocation/${fileItem.name}"
            val process = rclone.downloadFile(remote, fileItem, saveLocation)
            onProcess(process)
            if (process != null) {
                try {
                    process.waitFor()
                } catch (e: InterruptedException) {
                    if (!isCancelled()) {
                        FLog.e(TAG, "downloadAndOpen: error waiting for process", e)
                    }
                    process.destroy()
                    return@withContext null
                }
            }
            if (process != null && process.exitValue() == 0) {
                File(location).setReadOnly()
            }
            if (process != null && process.exitValue() != 0) {
                rclone.logErrorOutput(process)
            }
            if (process != null && process.exitValue() == 0) File(location) else null
        }

    fun createOpenIntent(
        file: File,
        mimeType: String?,
        openAs: Int,
    ): Intent {
        val sharedFileUri =
            FileProvider.getUriForFile(
                context,
                BuildConfig.APPLICATION_ID + ".fileprovider",
                file,
            )
        val intent = Intent(Intent.ACTION_VIEW, sharedFileUri)
        when (openAs) {
            OPEN_AS_TEXT -> {
                intent.setDataAndType(sharedFileUri, "text/*")
            }

            OPEN_AS_IMAGE -> {
                intent.setDataAndType(sharedFileUri, "image/*")
            }

            else -> {
                if (mimeType != null && "application/octet-stream" != mimeType) {
                    intent.setDataAndTypeAndNormalize(sharedFileUri, mimeType)
                } else {
                    intent.setDataAndType(sharedFileUri, "*/*")
                }
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return intent
    }

    suspend fun startStream(
        remote: RemoteItem,
        fileItem: FileItem,
        openAs: Int,
        onServeIntent: (Intent) -> Unit,
    ): Intent? =
        withContext(Dispatchers.IO) {
            val port = allocatePort(8080, true)
            val serve = Intent(context, StreamingService::class.java)
            onServeIntent(serve)
            serve.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
            serve.putExtra(StreamingService.REMOTE_ARG, remote)
            serve.putExtra(StreamingService.SERVE_ROOT_MODE, fileItem.rootMode)
            serve.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false)
            serve.putExtra(StreamingService.SERVE_PORT, port)
            // GH-87: Release old stream
            context.stopService(Intent(context, StreamingService::class.java))
            tryStartForegroundService(context, serve)

            val uri =
                Uri
                    .parse("http://127.0.0.1:$port")
                    .buildUpon()
                    .appendPath(fileItem.name)
                    .build()
            val viewIntent = createStreamViewIntent(uri, fileItem.mimeType, openAs)
            if (waitForStream(uri)) viewIntent else null
        }

    internal fun createStreamViewIntent(
        uri: Uri,
        mimeType: String,
        openAs: Int,
    ): Intent {
        val viewIntent = Intent(Intent.ACTION_VIEW)
        if (openAs == OPEN_AS_VIDEO) {
            viewIntent.setDataAndType(uri, "video/*")
        } else if (openAs == OPEN_AS_AUDIO) {
            viewIntent.setDataAndType(uri, "audio/*")
        } else if (mimeType.startsWith("audio/")) {
            viewIntent.setDataAndType(uri, "audio/*")
        } else if (mimeType.startsWith("video/")) {
            viewIntent.setDataAndType(uri, "video/*")
        } else {
            viewIntent.data = uri
        }
        return viewIntent
    }

    private suspend fun waitForStream(uri: Uri): Boolean {
        val client = OkHttpClient.Builder().build()
        val request =
            Request
                .Builder()
                .url(uri.toString())
                .head()
                .build()
        var waitTime = 30 * 1000L
        while (waitTime > 0) {
            val waitStart = System.nanoTime()
            var code = -1
            try {
                client.newCall(request).execute().use { response ->
                    code = response.code
                    FLog.v(STREAM_TASK_TAG, "Stream probe returned HTTP %d", code)
                }
            } catch (e: IOException) {
                FLog.v(STREAM_TASK_TAG, "doInBackground: Server not (yet) online")
            }
            if (code == 200) return true
            delay(250)
            val actualWait = (System.nanoTime() - waitStart) / 1_000_000
            waitTime -= actualWait
        }
        return false
    }

    companion object {
        private const val TAG = "FileOpenCoordinator"
        private const val STREAM_TASK_TAG = "StreamTask"
        const val OPEN_AS_VIDEO = 0
        const val OPEN_AS_AUDIO = 1
        const val OPEN_AS_TEXT = 1
        const val OPEN_AS_IMAGE = 2

        fun allocatePort(
            port: Int,
            allocateFallback: Boolean,
        ): Int {
            try {
                ServerSocket(port).use { serverSocket ->
                    serverSocket.reuseAddress = true
                    return serverSocket.localPort
                }
            } catch (e: IOException) {
                if (allocateFallback) {
                    return allocatePort(0, false)
                }
            }
            throw IllegalStateException("No port available")
        }
    }
}
