package ca.pkay.rcloneexplorer.Services

import android.app.IntentService
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.BroadcastReceivers.ServeCancelAction
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils


/**
 * Creates an IntentService.  Invoked by your subclass's constructor.
 */
class StreamingService : IntentService("ca.pkay.rcexplorer.streamingservice") {

    private lateinit var rclone: Rclone
    private var runningProcess: Process? = null

    companion object {
        private const val TAG = "StreamingService"
        const val SERVE_PATH_ARG = "ca.pkay.rcexplorer.streaming_service.arg1"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.streaming_service.arg2"
        const val SHOW_NOTIFICATION_TEXT = "ca.pkay.rcexplorer.streaming_service.arg3"
        const val SERVE_PORT = "ca.pkay.rcexplorer.streaming_service.arg4"
        const val SERVE_PROTOCOL = "ca.pkay.rcexplorer.serve_protocol"
        const val ALLOW_REMOTE_ACCESS = "ca.pkay.rcexplorer.allow_remote_access"
        const val AUTHENTICATION_USERNAME = "ca.pkay.rcexplorer.username"
        const val AUTHENTICATION_PASSWORD = "ca.pkay.rcexplorer.password"
        const val SERVE_HTTP = 11
        const val SERVE_WEBDAV = 12
        const val SERVE_FTP = 13
        const val SERVE_DLNA = 14
        private const val CHANNEL_ID = "ca.pkay.rcexplorer.streaming_channel"
        private const val CHANNEL_NAME = "Streaming service"
        private const val PERSISTENT_NOTIFICATION_ID = 179
    }

    override fun onCreate() {
        super.onCreate()
        setNotificationChannel()
        rclone = Rclone(this)
    }

    override fun onHandleIntent(intent: Intent?) {
        if (intent == null) {
            return
        }
        val servePath = intent.getStringExtra(SERVE_PATH_ARG)
        val remote: RemoteItem? = intent.getParcelableExtra(REMOTE_ARG)
        val showNotificationText = intent.getBooleanExtra(SHOW_NOTIFICATION_TEXT, false)
        val protocol = intent.getIntExtra(SERVE_PROTOCOL, SERVE_HTTP)
        val port = intent.getIntExtra(SERVE_PORT, 8080)
        val allowRemoteAccess = intent.getBooleanExtra(ALLOW_REMOTE_ACCESS, false)
        val authenticationUsername = intent.getStringExtra(AUTHENTICATION_USERNAME)
        val authenticationPassword = intent.getStringExtra(AUTHENTICATION_PASSWORD)

        var flags = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = PendingIntent.FLAG_IMMUTABLE
        }
        val foregroundIntent = Intent(this, StreamingService::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, flags)

        val cancelIntent = Intent(this, ServeCancelAction::class.java)
        val cancelPendingIntent = PendingIntent.getBroadcast(this, 0, cancelIntent, flags)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_streaming)
            .setContentTitle(getString(R.string.streaming_service_notification_title))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_cancel_download,
                getString(R.string.cancel),
                cancelPendingIntent
            )

        if (showNotificationText) {
            val uri = Uri.parse("http://127.0.0.1:$port")
            val webPageIntent = Intent(Intent.ACTION_VIEW, uri)
            webPageIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val webPagePendingIntent = PendingIntent.getActivity(this, 0, webPageIntent, flags)
            builder.setContentIntent(webPagePendingIntent)
            builder.setContentText(getString(R.string.streaming_service_notification_content, port))
        }

        startForeground(PERSISTENT_NOTIFICATION_ID, builder.build())

        val startedProcess = when (protocol) {
            SERVE_FTP -> rclone.serve(
                Rclone.SERVE_PROTOCOL_FTP, port, allowRemoteAccess, authenticationUsername,
                authenticationPassword, remote!!, servePath
            )
            SERVE_WEBDAV -> rclone.serve(
                Rclone.SERVE_PROTOCOL_WEBDAV, port, allowRemoteAccess, authenticationUsername,
                authenticationPassword, remote!!, servePath
            )
            SERVE_DLNA -> rclone.serve(
                Rclone.SERVE_PROTOCOL_DLNA, port, allowRemoteAccess, authenticationUsername,
                authenticationPassword, remote!!, servePath
            )
            else -> rclone.serve(
                Rclone.SERVE_PROTOCOL_HTTP, port, allowRemoteAccess, authenticationUsername,
                authenticationPassword, remote!!, servePath
            )
        }
        runningProcess = startedProcess

        if (startedProcess != null) {
            try {
                startedProcess.waitFor()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "onHandleIntent: error waiting for process", e)
            }
        }

        if (startedProcess != null && startedProcess.exitValue() != 0) {
            rclone.logErrorOutput(startedProcess)
        }

        stopForeground(true)
    }

    override fun onDestroy() {
        super.onDestroy()
        runningProcess?.destroy()
    }

    private fun setNotificationChannel() {
        NotificationUtils.createNotificationChannel(
            this,
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
            getString(R.string.streaming_service_notification_channel_description)
        )
    }
}
