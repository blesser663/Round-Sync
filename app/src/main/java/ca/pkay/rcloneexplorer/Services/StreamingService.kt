package ca.pkay.rcloneexplorer.Services

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.BroadcastReceivers.ServeCancelAction
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.services.ServeProcessOwner
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/**
 * Serves a remote over HTTP, WebDAV, FTP or DLNA while running as a foreground service.
 */
class StreamingService : Service() {
    private lateinit var rclone: Rclone
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var processOwner = ServeProcessOwner()
    private val starts = SyncServiceStarts { _ -> finishService() }

    @Volatile private var destroyed = false

    companion object {
        private const val TAG = "StreamingService"
        const val SERVE_PATH_ARG = "ca.pkay.rcexplorer.streaming_service.arg1"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.streaming_service.arg2"
        const val SERVE_ROOT_MODE = "ca.pkay.rcexplorer.streaming_service.root_mode"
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
        rclone = appContainer.rclone
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent == null) {
            starts.started(startId)
            starts.finished()
            return START_NOT_STICKY
        }
        val notification = buildNotification(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                PERSISTENT_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, notification)
        }
        val servePath = intent.getStringExtra(SERVE_PATH_ARG)
        val remote: RemoteItem? = intent.getParcelableExtra(REMOTE_ARG)
        val session =
            if (servePath != null && remote != null) {
                processOwner.beginSession()
            } else {
                null
            }
        starts.started(startId)
        serviceScope.launch {
            try {
                handleIntent(intent, servePath, remote, session)
            } finally {
                starts.finished()
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(intent: Intent): Notification {
        val showNotificationText = intent.getBooleanExtra(SHOW_NOTIFICATION_TEXT, false)
        val port = intent.getIntExtra(SERVE_PORT, 8080)
        val flags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else {
                0
            }
        val foregroundIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, flags)

        val cancelIntent = Intent(this, ServeCancelAction::class.java)
        val cancelPendingIntent = PendingIntent.getBroadcast(this, 0, cancelIntent, flags)

        val builder =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_streaming)
                .setContentTitle(getString(R.string.streaming_service_notification_title))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .addAction(
                    R.drawable.ic_cancel_download,
                    getString(R.string.cancel),
                    cancelPendingIntent,
                )

        if (showNotificationText) {
            val uri = Uri.parse("http://127.0.0.1:$port")
            val webPageIntent = Intent(Intent.ACTION_VIEW, uri)
            webPageIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val webPagePendingIntent = PendingIntent.getActivity(this, 0, webPageIntent, flags)
            builder.setContentIntent(webPagePendingIntent)
            builder.setContentText(getString(R.string.streaming_service_notification_content, port))
        }
        return builder.build()
    }

    private suspend fun handleIntent(
        intent: Intent,
        servePath: String?,
        remote: RemoteItem?,
        session: ServeProcessOwner.Session?,
    ) {
        if (servePath == null || remote == null || session == null) {
            FLog.w(TAG, "onStartCommand: missing serve path or remote")
            return
        }
        val startedProcess =
            spawnServeProcess(intent, remote, session, servePath)
        if (startedProcess != null) {
            waitForServeProcess(session, startedProcess)
        }
    }

    private suspend fun spawnServeProcess(
        intent: Intent,
        remote: RemoteItem,
        session: ServeProcessOwner.Session,
        servePath: String,
    ): Process? {
        if (!runInterruptible { processOwner.acquireSpawn(session) }) return null
        val startedProcess =
            try {
                when (processOwner.awaitCurrent(session)) {
                    ServeProcessOwner.AwaitResult.STALE -> {
                        null
                    }

                    ServeProcessOwner.AwaitResult.RETIRED_STILL_RUNNING -> {
                        FLog.w(TAG, "Previous serve process did not exit after force stop; aborting start")
                        Handler(Looper.getMainLooper()).post {
                            if (!destroyed && processOwner.isCurrent(session)) {
                                val stopId = starts.latestStopId() ?: return@post
                                ServiceCompat.stopForeground(
                                    this,
                                    ServiceCompat.STOP_FOREGROUND_REMOVE,
                                )
                                stopSelf(stopId)
                            }
                        }
                        null
                    }

                    ServeProcessOwner.AwaitResult.READY -> {
                        val rcloneProtocol =
                            when (intent.getIntExtra(SERVE_PROTOCOL, SERVE_HTTP)) {
                                SERVE_FTP -> Rclone.SERVE_PROTOCOL_FTP
                                SERVE_WEBDAV -> Rclone.SERVE_PROTOCOL_WEBDAV
                                SERVE_DLNA -> Rclone.SERVE_PROTOCOL_DLNA
                                else -> Rclone.SERVE_PROTOCOL_HTTP
                            }
                        val process =
                            rclone.serve(
                                rcloneProtocol,
                                intent.getIntExtra(SERVE_PORT, 8080),
                                intent.getBooleanExtra(ALLOW_REMOTE_ACCESS, false),
                                intent.getStringExtra(AUTHENTICATION_USERNAME),
                                intent.getStringExtra(AUTHENTICATION_PASSWORD),
                                remote,
                                servePath,
                                intent.getBooleanExtra(SERVE_ROOT_MODE, false),
                            )
                        if (process != null && processOwner.attach(session, process)) process else null
                    }
                }
            } finally {
                processOwner.releaseSpawn(session)
            }
        return startedProcess
    }

    private suspend fun waitForServeProcess(
        session: ServeProcessOwner.Session,
        startedProcess: Process,
    ) {
        try {
            val exitCode = runInterruptible { startedProcess.waitFor() }
            if (!destroyed && exitCode != 0) {
                rclone.logErrorOutput(startedProcess)
            }
        } finally {
            processOwner.release(session)
        }
    }

    private fun finishService() {
        Handler(Looper.getMainLooper()).post {
            if (destroyed) return@post
            val stopId = starts.latestStopIdIfIdle() ?: return@post
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(stopId)
        }
    }

    override fun onDestroy() {
        destroyed = true
        serviceScope.cancel()
        processOwner.shutdown()
        super.onDestroy()
    }

    private fun setNotificationChannel() {
        NotificationUtils.createNotificationChannel(
            this,
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
            getString(R.string.streaming_service_notification_channel_description),
        )
    }
}
