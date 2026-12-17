@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Services

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentCallbacks2
import android.content.Context
import android.util.SparseArray
import androidx.core.app.NotificationCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.NotificationUtils
import java.util.concurrent.TimeUnit

private const val RCD_PRESENTATION_TAG = "RcdService"

internal data class RcdJobStats(
    val running: Long,
    val finished: Long,
    val failed: Long,
) {
    companion object {
        fun from(status: SparseArray<RcloneRcd.JobStatusResponse>): RcdJobStats {
            var running = 0L
            var finished = 0L
            var failed = 0L
            for (i in 0 until status.size()) {
                val response = status.get(status.keyAt(i))
                if (response.finished) {
                    if (response.success) {
                        finished++
                    } else {
                        FLog.w(
                            RCD_PRESENTATION_TAG,
                            "Job (id=%d): %s",
                            response.id,
                            response.error,
                        )
                        failed++
                    }
                } else {
                    running++
                }
            }
            return RcdJobStats(running, finished, failed)
        }
    }
}

/** Pure service-lifetime decisions for memory-pressure shutdown. */
internal object RcdServiceLifecyclePolicy {
    const val ALIVE_SECONDS_LOW = 60
    const val ALIVE_SECONDS_CRITICAL = 30

    fun shouldShutdownOnTrim(
        level: Int,
        initNanosTimestamp: Long,
        nowNanos: Long,
    ): Boolean =
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                nowNanos >
                    initNanosTimestamp +
                    TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_CRITICAL.toLong())
            }

            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                nowNanos >
                    initNanosTimestamp +
                    TimeUnit.SECONDS.toNanos(ALIVE_SECONDS_LOW.toLong())
            }

            else -> {
                false
            }
        }
}

/** Builds and posts the rcd foreground-service notifications. */
internal class RcdServiceNotificationPresenter(
    private val context: Context,
    private val channelId: String,
    private val notificationId: Int,
    private val contentIntent: () -> PendingIntent,
    private val stopIntent: () -> PendingIntent,
) {
    fun buildInitialNotification(): Notification =
        NotificationCompat
            .Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_rclone_logo)
            .setContentTitle(context.getString(R.string.rcd_service_notification_running_in_background))
            .setContentText(context.getString(R.string.rcd_service_notification_no_active_jobs))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent())
            .addAction(
                R.drawable.ic_cancel_download,
                context.getString(R.string.rcd_service_notification_btn_stop_all),
                stopIntent(),
            ).build()

    fun showJobsUpdate(status: SparseArray<RcloneRcd.JobStatusResponse>): RcdJobStats {
        val stats = RcdJobStats.from(status)
        val statusLine =
            context.getString(
                R.string.rcd_service_notification_stats_template,
                stats.running,
                stats.finished,
                stats.failed,
            )
        val builder =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_rclone_logo)
                .setContentTitle(context.getString(R.string.rcd_service_notification_running_in_background))
                .setContentText(statusLine)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(contentIntent())
                .addAction(
                    R.drawable.ic_cancel_download,
                    context.getString(R.string.rcd_service_notification_btn_stop_all),
                    stopIntent(),
                )
        if (stats.running > 0) {
            builder.setOngoing(true).setProgress(100, 25, true)
        }
        NotificationUtils.createNotification(context, notificationId, builder.build())
        return stats
    }
}
