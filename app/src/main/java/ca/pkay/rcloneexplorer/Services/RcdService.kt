package ca.pkay.rcloneexplorer.Services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.SparseArray
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.FlagsUtil
import ca.pkay.rcloneexplorer.util.NotificationUtils
import java.util.concurrent.TimeUnit

private const val TAG = "RcdService"

class RcdService :
    Service(),
    RcloneRcd.JobsUpdateHandler {
    @Volatile private var rcloneRcd: RcloneRcd? = null

    @Volatile private var shutdown = false
    private val rcdLifecycleLock = Any()
    private var initNanosTimestamp = 0L

    private val binder: IBinder = RcdBinder()
    private var notificationManager: NotificationManagerCompat? = null

    internal var rcdFactory: (Context, RcloneRcd.JobsUpdateHandler?) -> RcloneRcd = { context, handler ->
        RcloneRcd(context, handler)
    }

    override fun onBind(intent: Intent): IBinder? {
        initNanosTimestamp = System.nanoTime()
        FLog.d(TAG, "onBind: client binds to service")
        return binder
    }

    override fun onRcdJobsUpdate(status: SparseArray<RcloneRcd.JobStatusResponse>) {
        if (shutdown) {
            FLog.w(TAG, "Ignoring jobs update after service shutdown")
            return
        }
        onNotifyUse()
        val flags = FlagsUtil.getFlagImmutable()
        val foregroundIntent = Intent(this, ca.pkay.rcloneexplorer.Activities.MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, foregroundIntent, flags)

        // build job statistics
        var running = 0L
        var finished = 0L
        var failed = 0L
        for (i in 0 until status.size()) {
            val key = status.keyAt(i)
            val response = status.get(key)
            if (response.finished) {
                if (response.success) {
                    finished++
                } else {
                    FLog.w(TAG, "Job (id=%d): %s", response.id, response.error)
                    failed++
                }
            } else {
                running++
            }
        }

        val statusLine =
            getString(R.string.rcd_service_notification_stats_template, running, finished, failed)

        val builder =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_rclone_logo)
                .setContentTitle(getString(R.string.rcd_service_notification_running_in_background))
                .setContentText(statusLine)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .addAction(
                    R.drawable.ic_cancel_download,
                    getString(R.string.rcd_service_notification_btn_stop_all),
                    stopServiceIntent(),
                )

        if (running > 0) {
            builder.setOngoing(true).setProgress(100, 25, true)
        }

        NotificationUtils.createNotification(this, PERSISTENT_NOTIFICATION_ID, builder.build())
    }

    fun manageJob(): RcloneRcd.JobStatusHandler =
        RcloneRcd.JobStatusHandler {
            // ignored, we already get updates over main
        }

    inner class RcdBinder : Binder() {
        fun getService(): RcdService {
            FLog.d(TAG, "getService: returning RcdService")
            return this@RcdService
        }
    }

    override fun onRebind(intent: Intent) {
        initNanosTimestamp = System.nanoTime()
        FLog.v(TAG, "onRebind: client binds again")
        super.onRebind(intent)
    }

    override fun onUnbind(intent: Intent): Boolean {
        FLog.v(TAG, "onUnbind: unbinding from client")
        return true
    }

    // called when at least one client requested binder. Does not imply startService / onStartCommand!
    override fun onCreate() {
        super.onCreate()
        initNanosTimestamp = System.nanoTime()
        FLog.d(TAG, "onCreate: service is being created")
        shutdown = false
        notificationManager = NotificationManagerCompat.from(applicationContext)
        setNotificationChannel()
    }

    // Called when service is startService()-ed
    @Suppress("DEPRECATION")
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        FLog.d(TAG, "onStartCommand: service onStart()")
        if (intent != null && ACTION_STOP_FOREGROUND == intent.action) {
            FLog.d(TAG, "Removing foreground service")
            shutdown()
            stopForeground(true)
            stopSelf()
        } else {
            resume()
            showNotification()
        }
        return START_NOT_STICKY
    }

    @Synchronized private fun resume() {
        shutdown = false
    }

    private fun showNotification() {
        val foregroundIntent = Intent(this, ca.pkay.rcloneexplorer.Activities.MainActivity::class.java)
        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                foregroundIntent,
                FlagsUtil.getFlagImmutable(),
            )

        val builder =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_rclone_logo)
                .setContentTitle(getString(R.string.rcd_service_notification_running_in_background))
                .setContentText(getString(R.string.rcd_service_notification_no_active_jobs))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .addAction(
                    R.drawable.ic_cancel_download,
                    getString(R.string.rcd_service_notification_btn_stop_all),
                    stopServiceIntent(),
                )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                PERSISTENT_NOTIFICATION_ID,
                builder.build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(PERSISTENT_NOTIFICATION_ID, builder.build())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        shutdown()
    }

    override fun onTaskRemoved(rootIntent: Intent) {
        FLog.v(TAG, "onTaskRemoved(%s)", rootIntent.toString())
        super.onTaskRemoved(rootIntent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        FLog.v(TAG, "onConfigurationChanged(%s)", newConfig.toString())
        super.onConfigurationChanged(newConfig)
    }

    /**
     * In general, reducing memory usage when requested by the system can result in improved user
     * experience. However, unloading resources must be weighed agains the cost of recreating the
     * resources when required. On device testing has shown that user activity causes high memory
     * pressure. The system does not seem to take into account that app components are currently in
     * use. Therefore, a recently used service ignores memory pressure signals.
     * @param level
     */
    override fun onTrimMemory(level: Int) {
        if (shutdown) {
            // Service is already in cached state, will be reaped completely if
            // the system really needs memory.
            return
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            val currentNanos = System.nanoTime()
            val graceNanos = initNanosTimestamp + TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_CRITICAL.toLong())
            if (currentNanos > graceNanos) {
                val actualSeconds = TimeUnit.NANOSECONDS.toSeconds(currentNanos - graceNanos)
                FLog.v(
                    TAG,
                    "Unprotected (%ds) memory critical (level=%d), shutdown requested",
                    actualSeconds,
                    level,
                )
                shutdownIfPossible()
            } else {
                FLog.v(TAG, "Protected memory critical (level=%d), ignoring signal", level)
            }
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val currentNanos = System.nanoTime()
            val graceNanos = initNanosTimestamp + TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_LOW.toLong())
            if (currentNanos > graceNanos) {
                FLog.v(TAG, "Unprotected memory low (level=%d), shutdown requested", level)
                shutdownIfPossible()
            } else {
                FLog.v(TAG, "Protected memory low (level=%d), ignoring signal", level)
            }
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            FLog.v(TAG, "Memory moderate (level=%d), ignoring signal", level)
        }
    }

    /**
     * Notify service that user is active. Some clients (e.g.
     * @{@link ca.pkay.rcloneexplorer.VirtualContentProvider}) may use the service for longer time
     * spans and can use this method to inform the service that when it s in use.
     *
     */
    fun onNotifyUse() {
        initNanosTimestamp = System.nanoTime()
    }

    @Suppress("DEPRECATION")
    private fun shutdownIfPossible() {
        val rcd =
            synchronized(this) {
                if (shutdown) return
                val current = rcloneRcd
                if (current == null || current.hasPendingJobs()) {
                    return
                }
                FLog.d(TAG, "No running jobs, killing service")
                shutdown = true
                rcloneRcd = null
                current
            }
        rcd.stopRcdAsync()
        stopForeground(true)
        stopSelf()
    }

    private fun shutdown() {
        val rcd =
            synchronized(this) {
                FLog.d(TAG, "Service shutting down")
                shutdown = true
                val current = rcloneRcd
                rcloneRcd = null
                current
            }
        rcd?.stopRcdAsync()
    }

    /**
     * If the service has been told to shutdown and waiting to be killed by OOM.
     * @return
     */
    fun isShutdown(): Boolean = shutdown

    private fun stopServiceIntent(): PendingIntent {
        val cancelIntent = Intent(this, RcdServiceAction::class.java)
        cancelIntent.action = RcdServiceAction.ACTION_STOP_ALL
        val flags = FlagsUtil.getFlagImmutable()
        return PendingIntent.getBroadcast(this, 0, cancelIntent, flags)
    }

    fun waitOnline(timeout: Long): Boolean {
        var retries = timeout / 150
        var online = false
        var interrupted = false
        while (retries > 0 && !online && !interrupted) {
            online = probeOnline()
            retries--
            if (!online) {
                interrupted = !pauseBeforeRetry()
            }
        }
        return online
    }

    private fun probeOnline(): Boolean {
        val rcd = rcloneRcd
        if (rcd == null || shutdown) return false
        return try {
            rcd.isOnline()
            true
        } catch (e: RcloneRcd.RcdIOException) {
            FLog.v(TAG, "rcd not yet online (%s)", e.javaClass.simpleName)
            false
        } catch (e: RcloneRcd.RcdOpException) {
            FLog.v(TAG, "rcd not yet online (%s)", e.javaClass.simpleName)
            false
        }
    }

    /** Returns false once the waiting thread was interrupted. */
    private fun pauseBeforeRetry(): Boolean =
        try {
            Thread.sleep(150)
            true
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            FLog.v(TAG, "rcd online wait interrupted (%s)", e.javaClass.simpleName)
            false
        }

    fun getLocalRcd(): RcloneRcd =
        synchronized(rcdLifecycleLock) {
            val existing =
                synchronized(this) {
                    check(!shutdown)
                    rcloneRcd
                }
            if (existing != null && existing.isAlive() && !existing.hasCrashed()) {
                return existing
            }
            if (existing != null) {
                if (existing.hasCrashed()) {
                    FLog.d(TAG, "Reviving rclone")
                }
                synchronized(this) {
                    if (rcloneRcd === existing) {
                        rcloneRcd = null
                    }
                }
                existing.stopRcd()
            }
            synchronized(this) { check(!shutdown) }
            FLog.d(TAG, "Creating rcd process")
            val created = rcdFactory(applicationContext, this)
            var started = false
            try {
                created.startRcd()
                started = true
                val cached =
                    synchronized(this) {
                        if (!shutdown) {
                            rcloneRcd = created
                            true
                        } else {
                            false
                        }
                    }
                if (!cached) {
                    runCatching { created.stopRcd() }
                    error("Service is shutting down")
                }
                created
            } finally {
                if (!started) runCatching { created.stopRcdAfterFailedStart() }
            }
        }

    private fun setNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW,
                )
            channel.description = getString(R.string.rcd_service_notification_channel_description)
            notificationManager!!.createNotificationChannel(channel)
        }
    }

    class RcdServiceAction : BroadcastReceiver() {
        override fun onReceive(
            context: Context,
            intent: Intent,
        ) {
            FLog.d(TAG, "Broadcast received")
            if (null == intent.action) {
                FLog.w(TAG, "Empty action received, something has gone wrong")
                return
            }
            when (intent.action) {
                ACTION_STOP_ALL -> {
                    FLog.d(TAG, "Requesting shutdown of RcdService")
                    context.stopService(Intent(context, RcdService::class.java))
                }

                ACTION_PAUSE -> {
                    FLog.w(TAG, "Pause not implemented")
                }

                else -> {
                    FLog.e(
                        TAG,
                        "Unknown action '%s' received. Check your code.",
                        intent.action,
                    )
                }
            }
        }

        companion object {
            const val ACTION_STOP_ALL = "ca.pkay.rcloneexplorer.RcdService.Stop"
            const val ACTION_PAUSE = "ca.pkay.rcloneexplorer.RcdService.Pause"
        }
    }

    companion object {
        private const val CHANNEL_ID = "ca.pkay.rcexplorer.rcd_channel"
        private const val CHANNEL_NAME = "Rclone"
        private const val PERSISTENT_NOTIFICATION_ID = 200
        const val ACTION_START_FOREGROUND = "ca.pkay.rcloneexplorer.RcdService.StartForeground"
        const val ACTION_STOP_FOREGROUND = "ca.pkay.rcloneexplorer.RcdService.StopForeground"

        /**
         * If the service was started 60 or less seconds ago, it ignores system memory pressure of
         * level [android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW].
         */
        private const val ALIVE_SECONDS_LOW = 60

        /**
         * If the service was started 30 or less seconds ago, it ignores system memory pressure of
         * level [android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL].
         */
        private const val ALIVE_SECONDS_CRITICAL = 30
    }
}
