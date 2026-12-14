package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.appContainer
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Parcel
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import androidx.work.ForegroundInfo
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.notifications.prototypes.WorkerNotification
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import org.json.JSONException
import org.json.JSONObject
import kotlin.random.Random
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification


class EphemeralWorker (private var mContext: Context, workerParams: WorkerParameters): CoroutineWorker(mContext, workerParams) {


    companion object {
        const val EPHEMERAL_TYPE = "TASK_EPHEMERAL_TYPE"
        const val REMOTE = "REMOTE"

        const val DOWNLOAD_TARGETPATH = "DOWNLOAD_TARGETPATH"
        const val DOWNLOAD_SOURCE = "DOWNLOAD_SOURCE"

        const val UPLOAD_FILE = "UPLOAD_FILE"
        const val UPLOAD_TARGETPATH = "UPLOAD_TARGETPATH"

        const val MOVE_FILE = "MOVE_FILE"
        const val MOVE_TARGETPATH = "MOVE_TARGETPATH"

        const val DELETE_FILE = "DELETE_FILE"
    }

    private var mNotificationManager: WorkerNotification? = null
    private val mPreferences = PreferenceManager.getDefaultSharedPreferences(mContext)
    private val statusObject = StatusObject(mContext)
    private val ongoingNotificationID = Random.nextInt(1, Int.MAX_VALUE)
    private var mTitle = ""
    @Volatile private var process: Process? = null
    @Volatile private var connectivityChanged = false

    override suspend fun doWork(): Result {
        val type = Type.values().firstOrNull { it.name == inputData.getString(EPHEMERAL_TYPE) }
            ?: return Result.failure()
        val manager = prepareNotificationManager(type)
        manager.setCancelId(id)
        mNotificationManager = manager
        mTitle = manager.initialTitle
        var registered = false
        var outcome = TransferOutcome.FAILED
        try {
            registerBroadcastReceivers()
            registered = true
            outcome = connectionFailure() ?: TransferOutcome.execute(type, { isStopped }) {
                val remote = requireNotNull(getRemoteitemFromParcel(REMOTE))
                val file = getCurrentFile()
                val initial = requireNotNull(manager.updateNotification(
                    mTitle, mTitle, arrayListOf(), 0, ongoingNotificationID
                ))
                promote(initial)
                if (isStopped || connectivityChanged) return@execute null
                val rclone = mContext.appContainer.rclone
                fun required(key: String) = requireNotNull(inputData.getString(key))
                val child = when (it) {
                    Type.DOWNLOAD -> rclone.downloadFile(remote, file, required(DOWNLOAD_TARGETPATH).also {
                        path -> require(path.isNotEmpty())
                    })
                    Type.UPLOAD -> rclone.uploadFile(remote, required(UPLOAD_TARGETPATH),
                        required(UPLOAD_FILE).also { path -> require(path.isNotEmpty()) })
                    Type.MOVE -> rclone.moveTo(remote, file, required(MOVE_TARGETPATH))
                    Type.DELETE -> rclone.deleteItems(remote, file)
                } ?: return@execute null
                process = child
                if (isStopped || connectivityChanged) return@execute null
                watchProcess(child) {
                    child.errorStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            try {
                                val entry = JSONObject(line)
                                if (entry.getString("level") in listOf("warning", "error")) {
                                    statusObject.parseLoglineToStatusObject(entry)
                                }
                                val notification = manager.updateNotification(
                                    mTitle, statusObject.notificationContent,
                                    statusObject.notificationBigText, statusObject.notificationPercent,
                                    ongoingNotificationID
                                )
                                if (notification != null) promote(notification)
                            } catch (_: JSONException) {
                                log("Ignoring malformed progress record")
                            }
                        }
                    }
                    child.waitFor()
                }
            }
        } catch (_: RuntimeException) {
            log("Transfer setup failed")
        } finally {
            process?.destroy()
            process = null
            if (registered) {
                runCatching { mContext.unregisterReceiver(connectivityChangeBroadcastReceiver) }
            }
            if (connectivityChanged) outcome = TransferOutcome.CONNECTIVITY_CHANGED
            if (isStopped) outcome = TransferOutcome.CANCELLED
            // Only the worker thread completes notifications, including after onStopped.
            runCatching { manager.cancelSyncNotification(ongoingNotificationID) }
            runCatching { postSync(outcome) }.onFailure { log("Unable to post completion") }
        }
        return if (outcome == TransferOutcome.SUCCESS) Result.success() else Result.failure()
    }

    fun prepareNotificationManager(type: Type): WorkerNotification {
        return when(type){
            Type.DOWNLOAD -> DownloadWorkerNotification(mContext)
            Type.UPLOAD -> UploadWorkerNotification(mContext)
            Type.DELETE -> DeleteWorkerNotification(mContext)
            Type.MOVE -> MoveWorkerNotification(mContext)
        }
    }

    private fun postSync(outcome: TransferOutcome) {
        val notificationId = System.currentTimeMillis().toInt()
        val message = when (outcome) {
            TransferOutcome.SUCCESS -> return showSuccessNotification(notificationId)
            TransferOutcome.CANCELLED -> return showCancelledNotification(notificationId)
            TransferOutcome.CONNECTIVITY_CHANGED -> R.string.operation_failed_data_change
            TransferOutcome.NO_UNMETERED -> R.string.operation_failed_no_unmetered
            TransferOutcome.NO_CONNECTION -> R.string.operation_failed_no_connection
            TransferOutcome.FAILED -> R.string.operation_failed_unknown_rclone_error
        }
        showFailNotification(notificationId, mContext.getString(message, mTitle))
    }

    private fun showCancelledNotification(notificationId: Int) {
        val content = mContext.getString(R.string.operation_failed_cancelled)
        SyncLog.info(mContext, mTitle, content)
        mNotificationManager?.showCancelledNotification(
            mTitle,
            content,
            notificationId,
            0
        )
    }

    private fun showSuccessNotification(notificationId: Int) {
        //Todo: Show sync-errors in notification. Also see line 169
        //Todo: This should be context dependend on the type. It is currently not!


        var message = mNotificationManager?.generateSuccessMessage(statusObject, getCurrentFile())?: "error"

        mNotificationManager?.showSuccessNotification(
            mTitle,
            message,
            notificationId
        )

        message += """
                        
        Est. Speed: ${statusObject.getEstimatedAverageSpeed()}
        Avg. Speed: ${statusObject.getLastItemAverageSpeed()}
                        """.trimIndent()
        //SyncLog.info(mContext, mContext.getString(R.string.operation_success, mTitle), message)
    }

    private fun showFailNotification(notificationId: Int, content: String, wasCancelled: Boolean = false) {
        var text = content
        //Todo: check if we should also add errors on success
        statusObject.printErrors()
        val errors = statusObject.getAllErrorMessages()
        if (errors.isNotEmpty()) {
            text += """
                        
                        
                        
                        ${statusObject.getAllErrorMessages()}
                        """.trimIndent()
        }

        var notifyTitle = mContext.getString(R.string.operation_failed)
        if (wasCancelled) {
            notifyTitle = mContext.getString(R.string.operation_failed_cancelled)
        }
        SyncLog.error(mContext, notifyTitle, "$mTitle: $text")
        mNotificationManager?.showFailedNotification(
            mTitle,
            text,
            notificationId,
           0
        )
    }

    private fun connectionFailure(): TransferOutcome? {
        val wifiOnly = mPreferences.getBoolean(mContext.getString(R.string.pref_key_wifi_only_transfers), false)
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        if (wifiOnly && connection === WifiConnectivitiyUtil.Connection.METERED) {
            return TransferOutcome.NO_UNMETERED
        } else if (connection === WifiConnectivitiyUtil.Connection.DISCONNECTED || connection === WifiConnectivitiyUtil.Connection.NOT_AVAILABLE) {
            return TransferOutcome.NO_CONNECTION
        }

        return null
    }

    private suspend fun promote(notification: Notification) {
        setForeground(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(ongoingNotificationID, notification, FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                ForegroundInfo(ongoingNotificationID, notification)
            }
        )
    }

    private fun log(message: String) {
        FLog.e(tag(), "EphemeralWorker: $message")
    }

    private fun getString(@StringRes resId: Int?): String {
        return if (resId == null) {
            "Error"
        } else {
            mContext.getString(resId)
        }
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
                if (connectionFailure() != null) {
                    connectivityChanged = true
                    process?.destroy()
                }
            }
        }

    private fun getFileitemFromParcel(key: String): FileItem {

        val sourceParcelByteArray = inputData.getByteArray(key)
        if(sourceParcelByteArray == null){
            log("No valid target was passed!")
            throw NullPointerException("The passed FileItem was null. We cannot continue!")
        }

        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(sourceParcelByteArray, 0, sourceParcelByteArray.size)
            parcel.setDataPosition(0)
            FileItem.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun getRemoteitemFromParcel(key: String): RemoteItem? {

        val sourceParcelByteArray = inputData.getByteArray(key)
        if(sourceParcelByteArray == null){
            log("No valid target was passed!")
            return null
        }

        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(sourceParcelByteArray, 0, sourceParcelByteArray.size)
            parcel.setDataPosition(0)
            RemoteItem.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun getCurrentFile(): FileItem {
        return when(Type.valueOf(inputData.getString(EPHEMERAL_TYPE)?:Type.DOWNLOAD.name)){
            Type.DOWNLOAD -> {
                getFileitemFromParcel(DOWNLOAD_SOURCE)
            }
            Type.UPLOAD -> {
                val pathAndName = inputData.getString(UPLOAD_FILE) ?: ""
                val name = pathAndName.substring(pathAndName.lastIndexOf("/")+1, pathAndName.length)
                val path = pathAndName.substring(0, pathAndName.lastIndexOf("/")+1)
                // TODO: Make this work properly! All the params are guessed!
                FileItem(
                        RemoteItem("", ""),
                        path,
                        name,
                        0L,
                        "modTime",
                        "mimeType",
                        false,
                        false)
            }
            Type.MOVE -> {
                getFileitemFromParcel(MOVE_FILE)
            }
            Type.DELETE -> {
                getFileitemFromParcel(DELETE_FILE)
            }
        }
    }
}
