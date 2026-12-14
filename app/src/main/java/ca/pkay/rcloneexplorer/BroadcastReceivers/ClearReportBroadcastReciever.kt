package ca.pkay.rcloneexplorer.BroadcastReceivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.datastore.preferences.core.edit
import ca.pkay.rcloneexplorer.notifications.ReportNotifications
import ca.pkay.rcloneexplorer.notifications.dataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ClearReportBroadcastReciever : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent) {
        val action = intent.action
        val key = when (action) {
            ReportNotifications.REPORT_SUCCESS_DELETE_INTENT ->
                ReportNotifications.NOTIFICATION_CACHE_SUCCESS_PREFERENCE
            ReportNotifications.REPORT_FAIL_DELETE_INTENT ->
                ReportNotifications.NOTIFICATION_CACHE_FAIL_PREFERENCE
            else -> return
        }
        if (context == null) return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job = scope.launch {
            try {
                context.applicationContext.dataStore.edit { settings ->
                    settings[key] = ""
                }
            } finally {
                pending.finish()
            }
        }
        job.invokeOnCompletion { scope.cancel() }
    }
}
