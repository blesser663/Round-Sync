package ca.pkay.rcloneexplorer.notifications

import android.content.Context
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications.Companion.GROUP_ID
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.SyncLog

/** Builds and posts sync result notifications and reports. */
internal class SyncNotificationPresenter(
    private val context: Context,
    private val notificationManager: SyncServiceNotifications,
    private val statusObject: StatusObject
) {
    fun prepareNotifications() {
        val channelGroup = context.getString(R.string.sync_service_notification_group)
        GenericSyncNotification(context).setNotificationChannel(
            SyncServiceNotifications.CHANNEL_ID,
            context.getString(R.string.sync_service_notification_channel_title),
            context.getString(R.string.sync_service_notification_channel_description),
            GROUP_ID,
            channelGroup
        )
        GenericSyncNotification(context).setNotificationChannel(
            SyncServiceNotifications.CHANNEL_SUCCESS_ID,
            context.getString(R.string.sync_service_notification_channel_success_title),
            context.getString(R.string.sync_service_notification_channel_success_description),
            GROUP_ID,
            channelGroup
        )
        GenericSyncNotification(context).setNotificationChannel(
            SyncServiceNotifications.CHANNEL_FAIL_ID,
            context.getString(R.string.sync_service_notification_channel_fail_title),
            context.getString(R.string.sync_service_notification_channel_fail_description),
            GROUP_ID,
            channelGroup
        )
        GenericSyncNotification(context).setNotificationChannel(
            ReportNotifications.CHANNEL_REPORT_ID,
            context.getString(R.string.sync_service_notification_channel_report_title),
            context.getString(R.string.sync_service_notification_channel_report_description),
            GROUP_ID,
            channelGroup
        )
    }

    suspend fun showCancelled(title: String, notificationId: Int, taskId: Long) {
        SyncLog.info(context, title, context.getString(R.string.operation_failed_cancelled))
        notificationManager.showCancelledNotificationOrReport(title, notificationId, taskId)
    }

    suspend fun showSuccess(title: String, notificationId: Int, taskId: Long) {
        var message = generateSuccessMessage(title)
        notificationManager.showSuccessNotificationOrReport(title, message, notificationId)
        message += """
            
        Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
        Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
        """.trimIndent()
        SyncLog.info(context, context.getString(R.string.operation_success, title), message)
    }

    fun generateSuccessMessage(title: String): String {
        val transfers = statusObject.getTransfers()
        val deletions = statusObject.getDeletions()
        if (transfers == 0) {
            return if (deletions == 0) {
                context.getString(R.string.operation_success_description_zero)
            } else {
                context.resources.getQuantityString(R.plurals.operation_description_deletions, deletions, deletions)
            }
        }
        val transferMessage = context.resources.getQuantityString(
            R.plurals.operation_success_description,
            transfers,
            title,
            statusObject.getSize(),
            transfers
        )
        if (deletions == 0) {
            return transferMessage
        }
        val deletionMessage = context.getString(R.string.operation_success_description_deletions_prefix, deletions)
        return "$transferMessage\n$deletionMessage"
    }

    suspend fun showFail(title: String, notificationId: Int, taskId: Long, content: String) {
        val text = buildString {
            append(content)
            val transfers = statusObject.getTransfers()
            if (transfers > 0) {
                append('\n')
                append(context.resources.getQuantityString(
                    R.plurals.operation_description_transfers,
                    transfers,
                    statusObject.getSize(),
                    transfers
                ))
            }
            val deletions = statusObject.getDeletions()
            if (deletions > 0) {
                append('\n')
                append(context.resources.getQuantityString(
                    R.plurals.operation_description_deletions,
                    deletions,
                    deletions
                ))
            }
            val errors = statusObject.getAllErrorMessages().trimEnd()
            if (errors.isNotEmpty()) {
                append("\n\n")
                append(errors)
            }
        }
        SyncLog.error(context, context.getString(R.string.operation_failed), "$title: $text")
        notificationManager.showFailedNotificationOrReport(title, text, notificationId, taskId)
    }
}
