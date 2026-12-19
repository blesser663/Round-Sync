package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.notifications.prototypes.WorkerNotification
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.SyncLog

/**
 * Posts completion notifications for ephemeral transfers, preserving the
 * existing success/cancel/failure messages and status-object error reporting.
 */
internal class EphemeralResultHandler(
    private val context: Context,
    private val title: String,
    private val notificationManager: WorkerNotification?,
    private val statusObject: StatusObject,
) {
    fun postSync(
        outcome: TransferOutcome,
        currentFile: () -> FileItem,
    ) {
        val notificationId = System.currentTimeMillis().toInt()
        if (outcome == TransferOutcome.SUCCESS) {
            showSuccessNotification(notificationId, currentFile)
            return
        }
        if (outcome == TransferOutcome.CANCELLED) {
            showCancelledNotification(notificationId)
            return
        }
        val message = requireNotNull(EphemeralOutcomePolicy.failureMessageRes(outcome))
        showFailNotification(notificationId, context.getString(message, title))
    }

    private fun showCancelledNotification(notificationId: Int) {
        val content = context.getString(R.string.operation_failed_cancelled)
        SyncLog.info(context, title, content)
        notificationManager?.showCancelledNotification(
            title,
            content,
            notificationId,
            0,
        )
    }

    private fun showSuccessNotification(
        notificationId: Int,
        currentFile: () -> FileItem,
    ) {
        // Todo: Show sync-errors in notification. Also see line 169
        // Todo: This should be context dependend on the type. It is currently not!

        var message = notificationManager?.generateSuccessMessage(statusObject, currentFile()) ?: "error"

        notificationManager?.showSuccessNotification(
            title,
            message,
            notificationId,
        )

        message +=
            """
                            
            Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
            Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
            """.trimIndent()
        // SyncLog.info(mContext, mContext.getString(R.string.operation_success, mTitle), message)
    }

    private fun showFailNotification(
        notificationId: Int,
        content: String,
        wasCancelled: Boolean = false,
    ) {
        var text = content
        // Todo: check if we should also add errors on success
        statusObject.printErrors()
        val errors = statusObject.getAllErrorMessages()
        if (errors.isNotEmpty()) {
            text +=
                """
                
                
                
                ${statusObject.getAllErrorMessages()}
                """.trimIndent()
        }

        var notifyTitle = context.getString(R.string.operation_failed)
        if (wasCancelled) {
            notifyTitle = context.getString(R.string.operation_failed_cancelled)
        }
        SyncLog.error(context, notifyTitle, "$title: $text")
        notificationManager?.showFailedNotification(
            title,
            text,
            notificationId,
            0,
        )
    }
}
