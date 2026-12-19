package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.util.ActivityHelper

internal data class ExplorerFolderServeRequest(
    val path: String,
    val startAtRoot: Boolean,
    val protocol: Int,
    val allowRemoteAccess: Boolean,
    val user: String,
    val password: String,
)

/** Builds serve intents, releases any previous server and starts the streaming service. */
internal class ExplorerServeCoordinator(
    private val stopService: (Context, Intent) -> Unit = { context, intent ->
        context.stopService(intent)
    },
    private val startForegroundService: (Context, Intent) -> Unit = { context, intent ->
        ActivityHelper.tryStartForegroundService(context, intent)
    },
) {
    fun serveFolder(
        context: Context,
        remote: RemoteItem,
        request: ExplorerFolderServeRequest,
    ) {
        // GH-87: Release old stream
        stopService(context, Intent(context, StreamingService::class.java))
        val serveProtocol = serveProtocolExtra(request.protocol) ?: return
        val intent =
            Intent(context, StreamingService::class.java).apply {
                putExtra(StreamingService.SERVE_PATH_ARG, request.path)
                putExtra(StreamingService.REMOTE_ARG, remote)
                putExtra(StreamingService.SERVE_ROOT_MODE, request.startAtRoot)
                putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                putExtra(StreamingService.ALLOW_REMOTE_ACCESS, request.allowRemoteAccess)
                putExtra(StreamingService.AUTHENTICATION_USERNAME, request.user)
                putExtra(StreamingService.AUTHENTICATION_PASSWORD, request.password)
                putExtra(StreamingService.SERVE_PROTOCOL, serveProtocol)
            }
        startForegroundService(context, intent)
    }

    fun serveFile(
        context: Context,
        remote: RemoteItem,
        path: String,
        startAtRoot: Boolean,
        serveProtocol: Int,
    ) {
        // GH-87: Release old server
        stopService(context, Intent(context, StreamingService::class.java))
        val intent =
            Intent(context, StreamingService::class.java).apply {
                putExtra(StreamingService.SERVE_PATH_ARG, path)
                putExtra(StreamingService.REMOTE_ARG, remote)
                putExtra(StreamingService.SERVE_ROOT_MODE, startAtRoot)
                putExtra(StreamingService.SERVE_PROTOCOL, serveProtocol)
                putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
            }
        startForegroundService(context, intent)
    }

    internal fun serveProtocolExtra(protocol: Int): Int? =
        when (protocol) {
            Rclone.SERVE_PROTOCOL_HTTP -> StreamingService.SERVE_HTTP
            Rclone.SERVE_PROTOCOL_FTP -> StreamingService.SERVE_FTP
            Rclone.SERVE_PROTOCOL_DLNA -> StreamingService.SERVE_DLNA
            Rclone.SERVE_PROTOCOL_WEBDAV -> StreamingService.SERVE_WEBDAV
            else -> null
        }
}
