package ca.pkay.rcloneexplorer.services

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.SparseArray
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class RcdServicePresentationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationManagerCompat.from(context).cancelAll()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                NotificationChannel(
                    CHANNEL_ID,
                    "Rclone",
                    NotificationManager.IMPORTANCE_LOW,
                )
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    @After
    fun tearDown() {
        NotificationManagerCompat.from(context).cancelAll()
    }

    private fun nanos(seconds: Long): Long = TimeUnit.SECONDS.toNanos(seconds)

    @Test
    fun memoryPressureHonorsRecentUseGracePeriods() {
        val started = 1_000L
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
                started,
                started + nanos(600),
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                started,
                started + nanos(60),
            ),
        )
        assertTrue(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                started,
                started + nanos(60) + 1,
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                started,
                started + nanos(30),
            ),
        )
        assertTrue(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                started,
                started + nanos(30) + 1,
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE - 1,
                started,
                started + nanos(600),
            ),
        )
    }

    @Test
    fun jobStatisticsClassifyRunningSucceededAndFailedJobs() {
        val status = SparseArray<RcloneRcd.JobStatusResponse>()
        status.put(1, job(1, finished = false, success = false))
        status.put(2, job(2, finished = true, success = true))
        status.put(3, job(3, finished = true, success = false, error = "boom"))

        assertEquals(RcdJobStats(running = 1, finished = 1, failed = 1), RcdJobStats.from(status))
    }

    @Test
    fun emptyJobListHasZeroStatistics() {
        assertEquals(RcdJobStats(0, 0, 0), RcdJobStats.from(SparseArray()))
    }

    @Test
    fun initialNotificationCarriesExpectedContentActionAndPriority() {
        val contentIntent = pendingIntent("content", 1)
        val stopIntent = pendingIntent("stop", 2)
        val presenter = presenter(contentIntent, stopIntent)

        val notification = presenter.buildInitialNotification()

        assertEquals(
            context.getString(R.string.rcd_service_notification_running_in_background),
            notification.extras.getString(Notification.EXTRA_TITLE),
        )
        assertEquals(
            context.getString(R.string.rcd_service_notification_no_active_jobs),
            notification.extras.getString(Notification.EXTRA_TEXT),
        )
        assertEquals(NotificationCompat.PRIORITY_LOW, notification.priority)
        assertEquals(contentIntent, notification.contentIntent)
        val actions = notification.actions
        assertNotNull(actions)
        assertEquals(1, actions.size)
        val action = actions.single()
        assertEquals(
            context.getString(R.string.rcd_service_notification_btn_stop_all),
            action.title.toString(),
        )
        assertEquals(R.drawable.ic_cancel_download, action.icon)
        assertEquals(stopIntent, action.actionIntent)
    }

    @Test
    fun showJobsUpdatePostsOngoingProgressNotificationForRunningJobs() {
        val contentIntent = pendingIntent("content", 3)
        val stopIntent = pendingIntent("stop", 4)
        val presenter = presenter(contentIntent, stopIntent)
        val status = SparseArray<RcloneRcd.JobStatusResponse>()
        status.put(1, job(1, finished = false, success = false))
        status.put(2, job(2, finished = true, success = true))
        status.put(3, job(3, finished = true, success = false, error = "boom"))

        val stats = presenter.showJobsUpdate(status)

        assertEquals(RcdJobStats(running = 1, finished = 1, failed = 1), stats)
        val notification = notificationManagerShadow().getNotification(NOTIFICATION_ID)
        assertNotNull(notification)
        assertEquals(
            context.getString(R.string.rcd_service_notification_stats_template, 1L, 1L, 1L),
            notification.extras.getString(Notification.EXTRA_TEXT),
        )
        assertEquals(
            context.getString(R.string.rcd_service_notification_running_in_background),
            notification.extras.getString(Notification.EXTRA_TITLE),
        )
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(100, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(25, notification.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(contentIntent, notification.contentIntent)
        val action = notification.actions.single()
        assertEquals(
            context.getString(R.string.rcd_service_notification_btn_stop_all),
            action.title.toString(),
        )
        assertEquals(stopIntent, action.actionIntent)
    }

    @Test
    fun showJobsUpdatePostsNonOngoingNotificationWithoutRunningJobs() {
        val presenter = presenter(pendingIntent("content", 5), pendingIntent("stop", 6))
        val status = SparseArray<RcloneRcd.JobStatusResponse>()
        status.put(1, job(1, finished = true, success = true))
        status.put(2, job(2, finished = true, success = false, error = "boom"))

        val stats = presenter.showJobsUpdate(status)

        assertEquals(RcdJobStats(running = 0, finished = 1, failed = 1), stats)
        val notification = notificationManagerShadow().getNotification(NOTIFICATION_ID)
        assertNotNull(notification)
        assertEquals(
            context.getString(R.string.rcd_service_notification_stats_template, 0L, 1L, 1L),
            notification.extras.getString(Notification.EXTRA_TEXT),
        )
        assertFalse(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertFalse(
            notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false),
        )
        assertEquals(1, notificationManagerShadow().allNotifications.size)
    }

    private fun presenter(
        contentIntent: PendingIntent,
        stopIntent: PendingIntent,
    ): RcdServiceNotificationPresenter =
        RcdServiceNotificationPresenter(
            context = context,
            channelId = CHANNEL_ID,
            notificationId = NOTIFICATION_ID,
            contentIntent = { contentIntent },
            stopIntent = { stopIntent },
        )

    private fun pendingIntent(
        action: String,
        requestCode: Int,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun notificationManagerShadow() =
        shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)

    private fun job(
        id: Int,
        finished: Boolean,
        success: Boolean,
        error: String? = null,
    ): RcloneRcd.JobStatusResponse =
        RcloneRcd.JobStatusResponse().apply {
            this.id = id
            this.finished = finished
            this.success = success
            this.error = error
        }

    private companion object {
        const val CHANNEL_ID = "rcd-presentation-test-channel"
        const val NOTIFICATION_ID = 4242
    }
}
