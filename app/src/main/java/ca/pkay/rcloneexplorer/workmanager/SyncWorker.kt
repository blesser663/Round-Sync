package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import androidx.annotation.StringRes
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.notifications.SyncNotificationPresenter
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Random
import java.util.concurrent.ConcurrentHashMap

class SyncWorker(
    private var mContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(mContext, workerParams) {
    companion object {
        const val TASK_ID = "TASK_ID"
        const val TASK_EPHEMERAL = "TASK_EPHEMERAL"
        private const val TAG = "SyncWorker"

        // those Extras do not follow the above schema, because they are exposed to external applications
        // That means shorter values make it easier to use. There is no other technical reason
        const val TASK_SYNC_ACTION = "START_TASK"
        const val TASK_CANCEL_ACTION = "CANCEL_TASK"
        const val EXTRA_TASK_ID = "task"

        // Todo: Allow SyncWorker to run in silent mode, or remove this!
        const val EXTRA_TASK_SILENT = "notification"
    }

    internal enum class FailureReason {
        NO_FAILURE,
        NO_UNMETERED,
        NO_CONNECTION,
        RCLONE_ERROR,
        CONNECTIVITY_CHANGED,
        CANCELLED,
    }

    // Objects
    private var mRclone = mContext.appContainer.rclone
    private var mRepository = mContext.appContainer.dataRepository
    private var mNotificationManager = SyncServiceNotifications(mContext)
    private val statusObject = StatusObject(mContext)
    private val notificationPresenter =
        SyncNotificationPresenter(
            mContext,
            mNotificationManager,
            statusObject,
        )
    private val mPreferences = PreferenceManager.getDefaultSharedPreferences(mContext)

    private val log2File =
        if (mPreferences.getBoolean(getString(R.string.pref_key_logs), false)) {
            Log2File(mContext)
        } else {
            null
        }

    @Volatile
    private var sConnectivityChanged = false

    @Volatile
    private var sRcloneProcess: Process? = null
    private var failureReason = FailureReason.NO_FAILURE
    private val ongoingNotificationID = Random().nextInt()

    // Task
    private lateinit var mTask: Task
    private var mTitle: String = mContext.getString(R.string.sync_service_notification_startingsync)

    override suspend fun doWork(): Result =
        if (inputData.keyValueMap.containsKey(TASK_ID)) {
            SyncExecutionGate.withTaskLock(inputData.getLong(TASK_ID, -1)) {
                runLoadedTask()
            }
        } else {
            runLoadedTask()
        }

    private suspend fun runLoadedTask(): Result {
        val task = loadTask()
        if (task == null) {
            SyncLog.error(mContext, mTitle, getString(R.string.operation_failed_notask))
            return Result.failure()
        }
        mTask = task
        return executeTask()
    }

    private suspend fun loadTask(): Task? {
        var task: Task? = null

        if (inputData.keyValueMap.containsKey(TASK_ID)) {
            val id = inputData.getLong(TASK_ID, -1)
            task = mRepository.getTask(id)
        }

        if (inputData.keyValueMap.containsKey(TASK_EPHEMERAL)) {
            val taskString = inputData.getString(TASK_EPHEMERAL) ?: ""
            if (taskString.isNotEmpty()) {
                try {
                    task = Json.decodeFromString<Task>(taskString)
                } catch (e: Exception) {
                    log("Could not deserialize")
                }
            }
        }
        return task
    }

    private suspend fun executeTask(): Result {
        runSyncWorkerAttempt(
            onCancellation = { failureReason = FailureReason.CANCELLED },
            onFailure = { e ->
                FLog.e(TAG, "Sync worker failed unexpectedly", e)
                if (failureReason == FailureReason.NO_FAILURE) {
                    failureReason = FailureReason.RCLONE_ERROR
                }
            },
            onFinally = {
                sRcloneProcess?.destroy()
                sRcloneProcess = null
                connectivityChangeReceiver.unregister()
                runCatching { mNotificationManager.cancelSyncNotification(ongoingNotificationID) }
                if (isStopped) {
                    failureReason = FailureReason.CANCELLED
                } else if (sConnectivityChanged) {
                    failureReason = FailureReason.CONNECTIVITY_CHANGED
                }
                // Complete notification and followup reporting even when the worker was stopped.
                withContext(NonCancellable) {
                    runCatching { postSync() }.onFailure {
                        FLog.e(TAG, "Unable to post sync result", it)
                    }
                }
            },
            block = {
                prepareNotifications()
                connectivityChangeReceiver.register()
                updateForegroundNotification(
                    mNotificationManager.updateSyncNotification(
                        mTitle,
                        mTitle,
                        ArrayList(),
                        0,
                        ongoingNotificationID,
                    ),
                )
                if (!isStopped && !sConnectivityChanged) {
                    handleTask()
                }
            },
        )
        return if (failureReason == FailureReason.NO_FAILURE) Result.success() else Result.failure()
    }

    private suspend fun handleTask() {
        mTitle = mTask.title
        mNotificationManager.setCancelId(id)
        val remoteItem = RemoteItem(mTask.remoteId, mTask.remoteType, "")

        if (mTask.title == "") {
            mTitle = mTask.remotePath
        }
        if (sConnectivityChanged) return
        if (arePreconditionsMet()) {
            val process = startSyncProcess(remoteItem) ?: return
            sRcloneProcess = process
            if (isStopped || sConnectivityChanged) {
                process.destroy()
            } else {
                watchProcess(process) { handleSync(process) }
                // A failed sync may still have transferred some files.
                sendUploadFinishedBroadcast(remoteItem.name, mTask.remotePath)
            }
        }
    }

    private suspend fun startSyncProcess(remoteItem: RemoteItem): Process? {
        val taskFilter = mTask.filterId?.let { mRepository.getFilter(it) }
        val taskFilterList = taskFilter?.getFilters() ?: ArrayList()
        if (isStopped || sConnectivityChanged) return null
        val process =
            mRclone.sync(
                remoteItem,
                mTask.localPath,
                mTask.remotePath,
                mTask.direction,
                mTask.md5sum,
                taskFilterList,
                mTask.deleteExcluded,
            )
        if (process == null) {
            log("Sync: No Rclone Process!")
            failureReason = FailureReason.RCLONE_ERROR
        }
        return process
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
                        updateForegroundNotification(
                            mNotificationManager.updateSyncNotification(
                                mTitle,
                                statusObject.notificationContent,
                                statusObject.notificationBigText,
                                statusObject.notificationPercent,
                                ongoingNotificationID,
                            ),
                        )
                    } catch (e: JSONException) {
                        log2File?.log(line)
                        FLog.e(TAG, "Could not parse rclone output", e)
                    }
                }
            }
            if (process.waitFor() != 0) {
                failureReason = FailureReason.RCLONE_ERROR
            }
        } catch (e: IOException) {
            failureReason = FailureReason.RCLONE_ERROR
            FLog.e(TAG, "Could not read rclone output", e)
        } catch (e: InterruptedException) {
            failureReason = FailureReason.CANCELLED
            Thread.currentThread().interrupt()
            FLog.e(TAG, "Interrupted while waiting for rclone", e)
        }
    }

    private suspend fun postSync() {
        val notificationId = System.currentTimeMillis().toInt()

        val content =
            when (failureReason) {
                FailureReason.NO_FAILURE -> {
                    persistCompletedBidirectionalTask()
                    notificationPresenter.showSuccess(mTitle, notificationId, mTask.id)
                    followupTask(mTask.onSuccessFollowup)
                    return
                }

                FailureReason.CANCELLED -> {
                    notificationPresenter.showCancelled(mTitle, notificationId, mTask.id)
                    return
                }

                FailureReason.CONNECTIVITY_CHANGED -> {
                    mContext.getString(R.string.operation_failed_data_change, mTitle)
                }

                FailureReason.NO_UNMETERED -> {
                    mContext.getString(R.string.operation_failed_no_unmetered, mTitle)
                }

                FailureReason.NO_CONNECTION -> {
                    mContext.getString(R.string.operation_failed_no_connection, mTitle)
                }

                FailureReason.RCLONE_ERROR -> {
                    mContext.getString(R.string.operation_failed_rclone_error, mTitle)
                }
            }
        notificationPresenter.showFail(mTitle, notificationId, mTask.id, content)
        followupTask(mTask.onFailFollowup)
    }

    private fun arePreconditionsMet(): Boolean {
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        return when (WorkerConnectivity.evaluate(connection, mTask.wifionly)) {
            ConnectionFailure.NO_UNMETERED -> {
                failureReason = FailureReason.NO_UNMETERED
                false
            }

            ConnectionFailure.NO_CONNECTION -> {
                failureReason = FailureReason.NO_CONNECTION
                false
            }

            null -> {
                true
            }
        }
    }

    private fun prepareNotifications() {
        notificationPresenter.prepareNotifications()
    }

    private fun sendUploadFinishedBroadcast(
        remote: String,
        path: String?,
    ) {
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

    private fun getString(
        @StringRes resId: Int,
    ): String = mContext.getString(resId)

    private val connectivityChangeReceiver =
        ConnectivityChangeReceiver(mContext) {
            if (::mTask.isInitialized &&
                WorkerConnectivity.evaluate(
                    WifiConnectivitiyUtil.dataConnection(applicationContext),
                    mTask.wifionly,
                ) != null
            ) {
                sConnectivityChanged = true
                sRcloneProcess?.destroy()
            }
        }

    private suspend fun persistCompletedBidirectionalTask() {
        val persistentTask =
            inputData.keyValueMap.containsKey(TASK_ID) &&
                !inputData.keyValueMap.containsKey(TASK_EPHEMERAL)
        if (!persistentTask) return
        try {
            SyncDirectionTransition.onSyncFinished(
                task = mTask,
                repository = mRepository,
                persistentTask = true,
                successful = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Could not persist completed bidirectional sync direction", e)
        }
    }

    private fun followupTask(followUpTaskID: Long?) {
        if (followUpTaskID == null || followUpTaskID == -1L) {
            return
        }
        mContext.appContainer.syncManager.queue(followUpTaskID)
    }
}

/**
 * Persists the one-time transition from the initial bisync direction to the
 * incremental bidirectional direction only after a successful run.
 */
internal object SyncDirectionTransition {
    suspend fun onSyncFinished(
        task: Task,
        repository: DataRepository,
        persistentTask: Boolean,
        successful: Boolean,
    ): Boolean {
        val current =
            if (successful && persistentTask && task.direction == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
                repository.getTask(task.id)
            } else {
                null
            }
        if (current == null || current.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            if (current != null) {
                task.direction = current.direction
            }
            return false
        }
        val updated =
            current.duplicate().apply {
                direction = SyncDirectionObject.SYNC_BIDIRECTIONAL
            }
        repository.updateTask(updated)
        task.direction = updated.direction
        return true
    }
}

/**
 * Serializes concurrent work for the same persistent task without chaining
 * WorkManager requests together. A failed or cancelled run releases the lock so
 * later queued runs still execute.
 */
internal object SyncExecutionGate {
    private class TaskLock {
        val mutex = Mutex()
        var users = 0
    }

    private val locks = ConcurrentHashMap<Long, TaskLock>()

    internal fun activeLockCount(): Int = locks.size

    suspend fun <T> withTaskLock(
        taskID: Long,
        block: suspend () -> T,
    ): T {
        val lock =
            locks.compute(taskID) { _, existing ->
                val selected = existing ?: TaskLock()
                selected.users++
                selected
            }!!
        try {
            return lock.mutex.withLock { block() }
        } finally {
            locks.compute(taskID) { _, existing ->
                if (existing !== lock) {
                    return@compute existing
                }
                lock.users--
                if (lock.users == 0) null else lock
            }
        }
    }
}

/**
 * Runs one sync worker attempt while guaranteeing cleanup and that coroutine
 * cancellation is propagated instead of being converted into Result.failure().
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun runSyncWorkerAttempt(
    onCancellation: () -> Unit,
    onFailure: (Exception) -> Unit,
    onFinally: suspend () -> Unit,
    block: suspend () -> Unit,
) {
    try {
        block()
    } catch (e: CancellationException) {
        onCancellation()
        throw e
    } catch (e: Exception) {
        onFailure(e)
    } finally {
        onFinally()
    }
}
