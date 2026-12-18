package ca.pkay.rcloneexplorer.notifications

import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import ca.pkay.rcloneexplorer.BroadcastReceivers.ClearReportBroadcastReciever
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.applicationPreferencesDataStore
import ca.pkay.rcloneexplorer.util.NotificationUtils
import kotlinx.coroutines.flow.first

val Context.dataStore: DataStore<Preferences>
    get() =
        applicationPreferencesDataStore(this, "notifications") { emptyList() }

class ReportNotifications(
    var mContext: Context,
) {
    companion object {
        const val CHANNEL_REPORT_ID = "ca.pkay.rcexplorer.sync_report"

        private const val NOTIFICATION_ID_SUCESS_REPORT = 90
        private const val NOTIFICATION_ID_FAIL_REPORT = 91

        const val REPORT_SUCCESS_DELETE_INTENT = "REPORT_SUCCESS_DELETE_INTENT"
        const val REPORT_FAIL_DELETE_INTENT = "REPORT_FAIL_DELETE_INTENT"

        val NOTIFICATION_CACHE_SUCCESS_PREFERENCE = stringPreferencesKey("NOTIFICATION_CACHE_SUCCESS")
        val NOTIFICATION_CACHE_FAIL_PREFERENCE = stringPreferencesKey("NOTIFICATION_CACHE_FAIL")
        val NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE = intPreferencesKey("NOTIFICATION_LAST_SUCCESS_ID")
        val NOTIFICATION_LAST_FAIL_ID_PREFERENCE = intPreferencesKey("NOTIFICATION_LAST_FAIL_ID")
    }

    suspend fun lastSuccededNotification(id: Int) {
        mContext.dataStore.edit { settings ->
            settings[NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE] = id
        }
    }

    suspend fun cancelLastSuccededNotification() {
        val preferences = mContext.dataStore.data.first()
        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel((preferences[NOTIFICATION_LAST_SUCCESS_ID_PREFERENCE] ?: 0))
    }

    private suspend fun appendReport(
        key: Preferences.Key<String>,
        title: String,
        line: String,
    ): String {
        val content = "$title: $line\n"
        val updated =
            mContext.dataStore.edit { settings ->
                val currentValue = settings[key] ?: ""
                settings[key] =
                    if (currentValue.isEmpty()) {
                        currentValue + content
                    } else {
                        content + currentValue
                    }
            }
        return updated[key] ?: content
    }

    suspend fun addToSuccessReport(
        title: String,
        line: String,
    ) {
        appendReport(NOTIFICATION_CACHE_SUCCESS_PREFERENCE, title, line)
    }

    suspend fun showSuccessReport(
        title: String,
        line: String,
    ) {
        val notificationContent = appendReport(NOTIFICATION_CACHE_SUCCESS_PREFERENCE, title, line)
        val builder =
            NotificationCompat
                .Builder(mContext, CHANNEL_REPORT_ID)
                .setSmallIcon(R.drawable.ic_twotone_cloud_done_24)
                .setContentTitle(mContext.getString(R.string.operation_report_success_title))
                .setContentText(
                    mContext.getString(
                        R.string.operation_report_success_short_content,
                        notificationContent.lines().size - 1,
                    ),
                ).setStyle(NotificationCompat.BigTextStyle().bigText(notificationContent))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setDeleteIntent(createDeleteIntent(REPORT_SUCCESS_DELETE_INTENT))

        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(NOTIFICATION_ID_SUCESS_REPORT)
        NotificationUtils.createNotification(mContext, NOTIFICATION_ID_SUCESS_REPORT, builder.build())
    }

    suspend fun lastFailedNotification(id: Int) {
        mContext.dataStore.edit { settings ->
            settings[NOTIFICATION_LAST_FAIL_ID_PREFERENCE] = id
        }
    }

    suspend fun cancelLastFailedNotification() {
        val preferences = mContext.dataStore.data.first()
        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel((preferences[NOTIFICATION_LAST_FAIL_ID_PREFERENCE] ?: 0))
    }

    suspend fun addToFailureReport(
        title: String,
        line: String,
    ) {
        appendReport(NOTIFICATION_CACHE_FAIL_PREFERENCE, title, line)
    }

    suspend fun showFailReport(
        title: String,
        line: String,
    ) {
        val notificationContent = appendReport(NOTIFICATION_CACHE_FAIL_PREFERENCE, title, line)
        val builder =
            NotificationCompat
                .Builder(mContext, CHANNEL_REPORT_ID)
                .setSmallIcon(R.drawable.ic_twotone_cloud_error_24)
                .setContentTitle(mContext.getString(R.string.operation_report_fail_title))
                .setContentText(
                    mContext.getString(
                        R.string.operation_report_fail_short_content,
                        notificationContent.lines().size - 1,
                    ),
                ).setStyle(NotificationCompat.BigTextStyle().bigText(notificationContent))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setDeleteIntent(createDeleteIntent(REPORT_FAIL_DELETE_INTENT))

        val notificationManager = NotificationManagerCompat.from(mContext)
        notificationManager.cancel(NOTIFICATION_ID_FAIL_REPORT)
        NotificationUtils.createNotification(mContext, NOTIFICATION_ID_FAIL_REPORT, builder.build())
    }

    private fun createDeleteIntent(action: String): PendingIntent? {
        val intent = Intent(mContext, ClearReportBroadcastReciever::class.java)
        intent.action = action
        return PendingIntent.getBroadcast(
            mContext,
            0,
            intent,
            PendingIntent.FLAG_ONE_SHOT or FLAG_IMMUTABLE,
        )
    }

    suspend fun getFailures(): Int {
        val preferences = mContext.dataStore.data.first()
        return (preferences[NOTIFICATION_CACHE_FAIL_PREFERENCE] ?: "").lines().size
    }

    suspend fun getSucesses(): Int {
        val preferences = mContext.dataStore.data.first()
        return (preferences[NOTIFICATION_CACHE_SUCCESS_PREFERENCE] ?: "").lines().size
    }
}
