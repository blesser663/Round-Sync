package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.appContainer
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.net.wifi.WifiManager
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.ForegroundInfo
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.notifications.GenericSyncNotification
import ca.pkay.rcloneexplorer.notifications.ReportNotifications
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications.Companion.GROUP_ID
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import kotlinx.serialization.json.Json
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Random

class SyncWorker (private var mContext: Context, workerParams: WorkerParameters): CoroutineWorker(mContext, workerParams) {

    companion object {
        const val TASK_ID = "TASK_ID"
        const val TASK_EPHEMERAL = "TASK_EPHEMERAL"
        private const val TAG = "SyncWorker"

        //those Extras do not follow the above schema, because they are exposed to external applications
        //That means shorter values make it easier to use. There is no other technical reason
        const val TASK_SYNC_ACTION = "START_TASK"
        const val TASK_CANCEL_ACTION = "CANCEL_TASK"
        const val EXTRA_TASK_ID = "task"

        // Todo: Allow SyncWorker to run in silent mode, or remove this!
        const val EXTRA_TASK_SILENT = "notification"
    }



    internal enum class FAILURE_REASON {
        NO_FAILURE, NO_UNMETERED, NO_CONNECTION, RCLONE_ERROR, CONNECTIVITY_CHANGED, CANCELLED
    }

    // Objects
    private var mRclone = mContext.appContainer.rclone
    private var mRepository = mContext.appContainer.dataRepository
    private var mNotificationManager = SyncServiceNotifications(mContext)
    private val mPreferences = PreferenceManager.getDefaultSharedPreferences(mContext)


    private val log2File = if (mPreferences.getBoolean(getString(R.string.pref_key_logs), false)) {
        Log2File(mContext)
    } else {
        null
    }

    @Volatile
    private var sConnectivityChanged = false
    @Volatile
    private var sRcloneProcess: Process? = null
    private val statusObject = StatusObject(mContext)
    private var failureReason = FAILURE_REASON.NO_FAILURE
    private val ongoingNotificationID = Random().nextInt()


    // Task
    private lateinit var mTask: Task
    private var mTitle: String = mContext.getString(R.string.sync_service_notification_startingsync)



    override suspend fun doWork(): Result {

        var ephemeralTask: Task? = null

        if(inputData.keyValueMap.containsKey(TASK_ID)){
            val id = inputData.getLong(TASK_ID, -1)
            ephemeralTask = mRepository.getTask(id)
        }

        if(inputData.keyValueMap.containsKey(TASK_EPHEMERAL)){
            val taskString = inputData.getString(TASK_EPHEMERAL) ?: ""
            if(taskString.isNotEmpty()) {
                try {
                    ephemeralTask = Json.decodeFromString<Task>(taskString)
                } catch (e: Exception) {
                    log("Could not deserialize")
                }
            }
        }

        if (ephemeralTask == null) {
            SyncLog.error(mContext, mTitle, getString(R.string.operation_failed_notask))
            return Result.failure()
        }

        mTask = ephemeralTask
        prepareNotifications()
        var receiverRegistered = false
        try {
            registerBroadcastReceivers()
            receiverRegistered = true
            updateForegroundNotification(mNotificationManager.updateSyncNotification(
                mTitle,
                mTitle,
                ArrayList(),
                0,
                ongoingNotificationID
            ))
            if (!isStopped) {
                handleTask()
            }
        } finally {
            sRcloneProcess?.destroy()
            sRcloneProcess = null
            if (receiverRegistered) {
                runCatching { mContext.unregisterReceiver(connectivityChangeBroadcastReceiver) }
            }
            mNotificationManager.cancelSyncNotification(ongoingNotificationID)
        }

        if (isStopped) {
            failureReason = FAILURE_REASON.CANCELLED
        } else if (sConnectivityChanged) {
            failureReason = FAILURE_REASON.CONNECTIVITY_CHANGED
        }
        postSync()
        return if (failureReason == FAILURE_REASON.NO_FAILURE) Result.success() else Result.failure()
    }

    private suspend fun handleTask() {
        mTitle = mTask.title
        mNotificationManager.setCancelId(id)
        val remoteItem = RemoteItem(mTask.remoteId, mTask.remoteType, "")

        if (mTask.title == "") {
            mTitle = mTask.remotePath
        }
        if(arePreconditionsMet()) {
            val taskFilter = mTask.filterId?.let { mRepository.getFilter(it) }
            val taskFilterList = taskFilter?.getFilters() ?: ArrayList()
            val process = mRclone.sync(
                remoteItem,
                mTask.localPath,
                mTask.remotePath,
                mTask.direction,
                mTask.md5sum,
                taskFilterList,
                mTask.deleteExcluded
            )
            if (process == null) {
                log("Sync: No Rclone Process!")
                failureReason = FAILURE_REASON.RCLONE_ERROR
                return
            }
            sRcloneProcess = process
            if (isStopped) {
                return
            }
            watchProcess(process) { handleSync(process) }
            // A failed sync may still have transferred some files.
            sendUploadFinishedBroadcast(remoteItem.name, mTask.remotePath)
        }
    }

    private suspend fun handleSync(process: Process) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_start_sync))
        try {
            process.errorStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    try {
                        val record = JSONObject(line)
                        val isError = record.optString("level") == "error"
                        if (isError) {
                            log2File?.log(line)
                        }
                        if (!isError && !record.has("stats")) {
                            continue
                        }
                        statusObject.parseLoglineToStatusObject(record)
                        updateForegroundNotification(mNotificationManager.updateSyncNotification(
                            mTitle,
                            statusObject.notificationContent,
                            statusObject.notificationBigText,
                            statusObject.notificationPercent,
                            ongoingNotificationID
                        ))
                    } catch (e: JSONException) {
                        log2File?.log(line)
                        FLog.e(TAG, "Could not parse rclone output", e)
                    }
                }
            }
            if (process.waitFor() != 0) {
                failureReason = FAILURE_REASON.RCLONE_ERROR
            }
        } catch (e: IOException) {
            failureReason = FAILURE_REASON.RCLONE_ERROR
            FLog.e(TAG, "Could not read rclone output", e)
        } catch (e: InterruptedException) {
            failureReason = FAILURE_REASON.RCLONE_ERROR
            Thread.currentThread().interrupt()
            FLog.e(TAG, "Interrupted while waiting for rclone", e)
        }
    }

    private suspend fun postSync() {
        val notificationId = System.currentTimeMillis().toInt()

        val content = when (failureReason) {
            FAILURE_REASON.NO_FAILURE -> {
                showSuccessNotification(notificationId)
                followupTask(mTask.onSuccessFollowup)
                return
            }
            FAILURE_REASON.CANCELLED -> {
                showCancelledNotification(notificationId)
                return
            }
            FAILURE_REASON.CONNECTIVITY_CHANGED -> {
                mContext.getString(R.string.operation_failed_data_change, mTitle)
            }
            FAILURE_REASON.NO_UNMETERED -> {
                mContext.getString(R.string.operation_failed_no_unmetered, mTitle)
            }
            FAILURE_REASON.NO_CONNECTION -> {
                mContext.getString(R.string.operation_failed_no_connection, mTitle)
            }
            FAILURE_REASON.RCLONE_ERROR -> {
                mContext.getString(R.string.operation_failed_rclone_error, mTitle)
            }
        }
        showFailNotification(notificationId, content)
        followupTask(mTask.onFailFollowup)
    }

    private suspend fun showCancelledNotification(notificationId: Int) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_failed_cancelled))
        mNotificationManager.showCancelledNotificationOrReport(
            mTitle,
            notificationId,
            mTask.id
        )
    }

    private suspend fun showSuccessNotification(notificationId: Int) {
        var message = generateSuccessMessage()
        mNotificationManager.showSuccessNotificationOrReport(
            mTitle,
            message,
            notificationId
        )

        message += """
                        
        Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
        Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
                        """.trimIndent()
        SyncLog.info(mContext, mContext.getString(R.string.operation_success, mTitle), message)
    }

    private fun generateSuccessMessage(): String {
        val transfers = statusObject.getTransfers()
        val deletions = statusObject.getDeletions()
        if (transfers == 0) {
            return if (deletions == 0) {
                getString(R.string.operation_success_description_zero)
            } else {
                mContext.resources.getQuantityString(R.plurals.operation_description_deletions, deletions, deletions)
            }
        }
        val transferMessage = mContext.resources.getQuantityString(
                R.plurals.operation_success_description,
                transfers,
                mTitle,
                statusObject.getSize(),
                transfers
        )
        if (deletions == 0) {
            return transferMessage
        }
        val deletionMessage = mContext.getString(R.string.operation_success_description_deletions_prefix, deletions)
        return "$transferMessage\n$deletionMessage"
    }

    private suspend fun showFailNotification(notificationId: Int, content: String) {
        val text = buildString {
            append(content)
            val transfers = statusObject.getTransfers()
            if (transfers > 0) {
                append('\n')
                append(mContext.resources.getQuantityString(
                    R.plurals.operation_description_transfers,
                    transfers,
                    statusObject.getSize(),
                    transfers
                ))
            }
            val deletions = statusObject.getDeletions()
            if (deletions > 0) {
                append('\n')
                append(mContext.resources.getQuantityString(R.plurals.operation_description_deletions, deletions, deletions))
            }
            val errors = statusObject.getAllErrorMessages().trimEnd()
            if (errors.isNotEmpty()) {
                append("\n\n")
                append(errors)
            }
        }
        SyncLog.error(mContext, getString(R.string.operation_failed), "$mTitle: $text")
        mNotificationManager.showFailedNotificationOrReport(
            mTitle,
            text,
            notificationId,
            mTask.id
        )
    }

    private fun arePreconditionsMet(): Boolean {
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        if (mTask.wifionly && connection === WifiConnectivitiyUtil.Connection.METERED) {
            failureReason = FAILURE_REASON.NO_UNMETERED
            return false
        } else if (connection === WifiConnectivitiyUtil.Connection.DISCONNECTED || connection === WifiConnectivitiyUtil.Connection.NOT_AVAILABLE) {
            failureReason = FAILURE_REASON.NO_CONNECTION
            return false
        }

        return true
    }

    private fun prepareNotifications() {

        GenericSyncNotification(mContext).setNotificationChannel(
                SyncServiceNotifications.CHANNEL_ID,
                getString(R.string.sync_service_notification_channel_title),
                getString(R.string.sync_service_notification_channel_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        GenericSyncNotification(mContext).setNotificationChannel(
            SyncServiceNotifications.CHANNEL_SUCCESS_ID,
            getString(R.string.sync_service_notification_channel_success_title),
            getString(R.string.sync_service_notification_channel_success_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        GenericSyncNotification(mContext).setNotificationChannel(
            SyncServiceNotifications.CHANNEL_FAIL_ID,
            getString(R.string.sync_service_notification_channel_fail_title),
            getString(R.string.sync_service_notification_channel_fail_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )
        GenericSyncNotification(mContext).setNotificationChannel(
            ReportNotifications.CHANNEL_REPORT_ID,
            getString(R.string.sync_service_notification_channel_report_title),
            getString(R.string.sync_service_notification_channel_report_description),
                GROUP_ID,
                getString(R.string.sync_service_notification_group)
        )

    }

    private fun sendUploadFinishedBroadcast(remote: String, path: String?) {
        val intent = Intent()
        intent.action = getString(R.string.background_service_broadcast)
        intent.putExtra(getString(R.string.background_service_broadcast_data_remote), remote)
        intent.putExtra(getString(R.string.background_service_broadcast_data_path), path)
        LocalBroadcastManager.getInstance(mContext).sendBroadcast(intent)
    }

    // Creates an instance of ForegroundInfo which can be used to update the
    // ongoing notification.
    private suspend fun updateForegroundNotification(notification: Notification?) {
        notification?.let {
            setForeground(ForegroundInfo(ongoingNotificationID, it, FOREGROUND_SERVICE_TYPE_DATA_SYNC))
        }
    }


    private fun log(message: String) {
        FLog.e(TAG, "SyncWorker: $message")
    }

    private fun getString(@StringRes resId: Int): String {
        return mContext.getString(resId)
    }

    private fun registerBroadcastReceivers() {
        val intentFilter = IntentFilter()
        intentFilter.addAction(WifiManager.SUPPLICANT_CONNECTION_CHANGE_ACTION)
        ContextCompat.registerReceiver(
            mContext,
            connectivityChangeBroadcastReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private val connectivityChangeBroadcastReceiver: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                sConnectivityChanged = true
            }
        }

    private fun followupTask(followUpTaskID: Long?) {
        if (followUpTaskID == null || followUpTaskID == -1L) {
            return
        }
        mContext.appContainer.syncManager.queue(followUpTaskID)
    }
}
