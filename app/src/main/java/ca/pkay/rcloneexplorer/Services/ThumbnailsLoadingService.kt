package ca.pkay.rcloneexplorer.Services

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.services.ServeProcessOwner
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.FlagsUtil
import ca.pkay.rcloneexplorer.util.NotificationUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

class ThumbnailsLoadingService : Service() {
    private lateinit var rclone: Rclone
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var processOwner = ServeProcessOwner()
    private val starts = SyncServiceStarts { _ -> finishService() }

    @Volatile private var destroyed = false

    companion object {
        private const val TAG = "ThumbnailsLoadingSvc"
        const val REMOTE_ARG = "ca.pkay.rcexplorer.ThumbnailsLoadingService.REMOTE_ARG"
        const val SERVE_ROOT_MODE = "ca.pkay.rcexplorer.ThumbnailsLoadingService.SERVE_ROOT_MODE"
        const val HIDDEN_PATH = "ca.pkay.rcexplorer.ThumbnailsLoadingService.HIDDEN_PATH"
        const val SERVER_PORT = "ca.pkay.rcexplorer.ThumbnailsLoadingService.PORT"
        private const val CHANNEL_ID = "ca.pkay.rcexplorer.thumbnails_channel"
        private const val CHANNEL_NAME = "Thumbnail service"
        private const val PERSISTENT_NOTIFICATION_ID = 180
    }

    override fun onCreate() {
        super.onCreate()
        rclone = appContainer.rclone
        NotificationUtils.createNotificationChannel(
            this,
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
            getString(R.string.streaming_service_notification_channel_description),
        )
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
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                PERSISTENT_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, notification)
        }
        val remote: RemoteItem? = intent.getParcelableExtra(REMOTE_ARG)
        val session =
            if (remote != null) {
                processOwner.beginSession()
            } else {
                null
            }
        starts.started(startId)
        serviceScope.launch {
            try {
                handleIntent(intent, remote, session)
            } finally {
                starts.finished()
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val foregroundIntent = Intent(this, ca.pkay.rcloneexplorer.Activities.MainActivity::class.java)
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                foregroundIntent,
                FlagsUtil.getFlagImmutable(),
            )
        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rclone_logo)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.loading))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private suspend fun handleIntent(
        intent: Intent,
        remote: RemoteItem?,
        session: ServeProcessOwner.Session?,
    ) {
        if (remote == null || session == null) {
            FLog.w(TAG, "onHandleIntent: missing remote")
            return
        }
        val hiddenPath = "/" + intent.getStringExtra(HIDDEN_PATH) + '/' + remote.name
        val serverPort = intent.getIntExtra(SERVER_PORT, 29179)
        FLog.d(TAG, "onHandleIntent: hiddenPath=%s", hiddenPath)
        if (!runInterruptible { processOwner.acquireSpawn(session) }) return
        val runningProcess =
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
                        val process =
                            rclone.serve(
                                Rclone.SERVE_PROTOCOL_HTTP,
                                serverPort,
                                false,
                                null,
                                null,
                                remote,
                                "",
                                hiddenPath,
                                intent.getBooleanExtra(SERVE_ROOT_MODE, false),
                            )
                        if (process != null && processOwner.attach(session, process)) process else null
                    }
                }
            } finally {
                processOwner.releaseSpawn(session)
            }
        if (runningProcess != null) {
            try {
                if (appContainer.settingsStore.get().logs) {
                    serviceScope.launch { rclone.logErrorOutput(runningProcess) }
                }
                runInterruptible { runningProcess.waitFor() }
            } finally {
                processOwner.release(session)
            }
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
}
