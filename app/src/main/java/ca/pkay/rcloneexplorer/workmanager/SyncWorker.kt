package ca.pkay.rcloneexplorer.workmanager

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import androidx.annotation.StringRes
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Log2File
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.notifications.SyncNotificationPresenter
import ca.pkay.rcloneexplorer.notifications.SyncServiceNotifications
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.rclone.LocalStorageUnavailableException
import ca.pkay.rcloneexplorer.rclone.RclonePaths
import ca.pkay.rcloneexplorer.rclone.RemoteLookupResult
import ca.pkay.rcloneexplorer.sync.syncIdentity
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

@Suppress("LargeClass")
class SyncWorker(
    private var mContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(mContext, workerParams) {
    companion object {
        const val TASK_ID = "TASK_ID"
        const val TASK_EPHEMERAL = "TASK_EPHEMERAL"
        const val FOLLOWUP_CHAIN = "FOLLOWUP_CHAIN"
        const val CONFIG_GENERATION = ConfigurationGeneration.REQUEST_KEY
        private const val TAG = "SyncWorker"

        // those Extras do not follow the above schema, because they are exposed to external applications
        // That means shorter values make it easier to use. There is no other technical reason
        const val TASK_SYNC_ACTION = "START_TASK"
        const val TASK_CANCEL_ACTION = "CANCEL_TASK"
        const val EXTRA_TASK_ID = "task"

        // Todo: Allow SyncWorker to run in silent mode, or remove this!
        const val EXTRA_TASK_SILENT = "notification"

        /**
         * Ownership key scoped to a single persistent sync task. Different
         * tasks, sync tasks versus ephemeral transfers, and sync tasks targeting
         * overlapping remote paths are not serialized under one key.
         */
        internal fun syncOwnershipKey(taskId: Long): String = "sync-task:$taskId"
    }

    internal enum class FailureReason {
        NO_FAILURE,
        NO_UNMETERED,
        NO_CONNECTION,
        RCLONE_ERROR,
        CONNECTIVITY_CHANGED,
        CANCELLED,
        INITIALIZATION_PERSISTENCE_FAILED,
        TASK_DELETED,
        REMOTE_RESOLUTION_FAILED,
        FOLLOWUP_CYCLE,
        FILTER_MISSING,
        LOCAL_STORAGE_UNAVAILABLE,
        PROCESS_STILL_RUNNING,
        INVALID_SYNC_TARGET,
        REMOTE_PATH_RESELECTION_REQUIRED,
        STALE_CONFIGURATION,
    }

    // Objects
    internal var mRclone = mContext.appContainer.rclone
    internal var mRepository = mContext.appContainer.dataRepository
    private var mNotificationManager = SyncServiceNotifications(mContext)
    private val statusObject = StatusObject(mContext)
    private val notificationPresenter =
        SyncNotificationPresenter(
            mContext,
            mNotificationManager,
            statusObject,
        )
    internal var resultPresenter: SyncResultPresenter =
        object : SyncResultPresenter {
            override suspend fun showCancelled(
                title: String,
                notificationId: Int,
                taskId: Long,
            ) {
                notificationPresenter.showCancelled(title, notificationId, taskId)
            }

            override suspend fun showSuccess(
                title: String,
                notificationId: Int,
                taskId: Long,
            ) {
                notificationPresenter.showSuccess(title, notificationId, taskId)
            }

            override suspend fun showFail(
                title: String,
                notificationId: Int,
                taskId: Long,
                content: String,
            ) {
                notificationPresenter.showFail(title, notificationId, taskId, content)
            }
        }
    internal var followupScheduler: (Long, List<Long>) -> Unit = { taskId, chain ->
        mContext.appContainer.syncManager.queueFollowup(taskId, chain)
    }
    private val mPreferences = PreferenceManager.getDefaultSharedPreferences(mContext)
    internal var pendingConfigurationReconciler: suspend () -> Unit = {
        mContext.appContainer.triggerService.reconcileAfterImportLocked(emptyList())
    }
    internal var initialSyncStore: InitialSyncCompletionStore =
        SharedPreferencesInitialSyncCompletionStore(mContext)
    private val initializationRecoveryGuard = InitializationRecoveryGuard(mContext.filesDir)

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
    private var activeProcessLease: ProcessOwnershipRegistry.Lease? = null
    internal var processOwnershipRegistry: ProcessOwnershipRegistry = ProcessOwnership.registry
    internal val hasRetainedProcessReference: Boolean
        get() = sRcloneProcess != null
    internal var syncProcessExitedSuccessfully = false
    internal var failureReason = FailureReason.NO_FAILURE
    private val ongoingNotificationID = Random().nextInt()

    // Task
    internal lateinit var mTask: Task
    private var mTitle: String = mContext.getString(R.string.sync_service_notification_startingsync)
    private val followupChain: List<Long> = SyncFollowupChain.decode(inputData)

    override suspend fun doWork(): Result {
        if (!ConfigurationGenerationGate.withLock { isRequestGenerationCurrent() }) {
            FLog.w(TAG, "Rejecting stale sync request after configuration change")
            return Result.failure()
        }
        return if (inputData.keyValueMap.containsKey(TASK_ID)) {
            SyncExecutionGate.withTaskLock(inputData.getLong(TASK_ID, -1)) {
                runLoadedTask()
            }
        } else {
            runLoadedTask()
        }
    }

    private sealed interface TaskLoad {
        data object Stale : TaskLoad

        data class Loaded(
            val task: Task?,
        ) : TaskLoad
    }

    private suspend fun loadTaskForExecution(): TaskLoad =
        ConfigurationGenerationGate.withLock {
            if (!isRequestGenerationCurrent()) {
                return@withLock TaskLoad.Stale
            }
            val task = loadTask()
            if (task == null) {
                if (inputData.keyValueMap.containsKey(TASK_ID)) {
                    clearPendingInitialization(
                        inputData.getLong(TASK_ID, -1),
                        "Could not clear bidirectional initialization marker for missing task",
                    )
                }
            } else if (isPersistentTask() && task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
                clearPendingInitialization(
                    task.id,
                    "Could not clear stale bidirectional initialization marker",
                )
            }
            TaskLoad.Loaded(task)
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun isRequestGenerationCurrent(): Boolean {
        // Always called while holding ConfigurationGenerationGate. Recovering
        // and reconciling here ensures a crash-interrupted import advances the
        // generation and completes pending trigger reconciliation before any
        // queued request is accepted or rejected. A reconciliation failure
        // keeps the durable marker for retry and fails this request closed so
        // work does not run while schedules are unreconciled.
        val reconciled =
            try {
                reconcilePendingConfigurationIfNeededLocked(mContext, pendingConfigurationReconciler)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                FLog.e(TAG, "Unable to recover pending configuration generation", e)
                false
            } catch (e: Exception) {
                FLog.e(TAG, "Unable to reconcile pending configuration work", e)
                false
            }
        return reconciled &&
            ConfigurationGeneration.isCurrent(
                mContext,
                inputData.getLong(CONFIG_GENERATION, 0L),
            )
    }

    private suspend fun runLoadedTask(): Result =
        when (val loaded = loadTaskForExecution()) {
            TaskLoad.Stale -> {
                FLog.w(TAG, "Rejecting stale sync request after configuration change")
                Result.failure()
            }

            is TaskLoad.Loaded -> {
                val task = loaded.task
                if (task == null) {
                    SyncLog.error(mContext, mTitle, getString(R.string.operation_failed_notask))
                    Result.failure()
                } else {
                    mTask = task
                    if (SyncFollowupChain.contains(followupChain, task.id)) {
                        mTitle = task.title.ifEmpty { task.remotePath }
                        failureReason = FailureReason.FOLLOWUP_CYCLE
                        log("Blocked repeated follow-up task ${task.id}")
                        SyncLog.error(
                            mContext,
                            mTitle,
                            mContext.getString(R.string.operation_failed_followup_cycle, mTitle),
                        )
                        executeTask()
                    } else {
                        executeTask()
                    }
                }
            }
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
                val residualProcess = cleanupOwnedProcess()
                reconcileFailureReason(residualProcess)
                connectivityChangeReceiver.unregister()
                runCatching { mNotificationManager.cancelSyncNotification(ongoingNotificationID) }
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
                if (failureReason == FailureReason.NO_FAILURE && !isStopped && !sConnectivityChanged) {
                    handleTask()
                }
            },
        )
        return if (failureReason == FailureReason.NO_FAILURE) Result.success() else Result.failure()
    }

    /**
     * Settles the final failure reason after bounded cleanup has completed.
     * A surviving child must stay visible as PROCESS_STILL_RUNNING and terminal
     * pre-execution/follow-up/conflict reasons must not be overwritten by
     * cancellation or connectivity flags observed later. Workers only set
     * PROCESS_STILL_RUNNING here when cleanup still found a live child, or when
     * ownership acquisition refused to start a conflicting run.
     */
    private fun reconcileFailureReason(residualProcess: Boolean) {
        if (residualProcess) {
            failureReason = FailureReason.PROCESS_STILL_RUNNING
            log(
                "rclone process survived bounded cleanup for task " +
                    if (::mTask.isInitialized) "${mTask.id}" else "unknown",
            )
            return
        }
        if (isTerminalFailureReason(failureReason)) {
            return
        }
        if (syncProcessExitedSuccessfully) {
            failureReason = FailureReason.NO_FAILURE
        } else if (isStopped) {
            failureReason = FailureReason.CANCELLED
        } else if (sConnectivityChanged) {
            failureReason = FailureReason.CONNECTIVITY_CHANGED
        }
    }

    private fun isTerminalFailureReason(reason: FailureReason): Boolean =
        when (reason) {
            FailureReason.FOLLOWUP_CYCLE,
            FailureReason.FILTER_MISSING,
            FailureReason.LOCAL_STORAGE_UNAVAILABLE,
            FailureReason.PROCESS_STILL_RUNNING,
            FailureReason.INVALID_SYNC_TARGET,
            FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
            FailureReason.STALE_CONFIGURATION,
            -> {
                true
            }

            else -> {
                false
            }
        }

    internal suspend fun handleTask() {
        mTitle = mTask.title
        mNotificationManager.setCancelId(id)

        if (mTask.title == "") {
            mTitle = mTask.remotePath
        }
        if (!prepareTaskForStart()) return
        val lease = processOwnershipRegistry.acquire(syncOwnershipKey(mTask.id))
        if (lease == null) {
            failureReason = FailureReason.PROCESS_STILL_RUNNING
            log("A previous rclone process is still running for task ${mTask.id}")
            return
        }
        activeProcessLease = lease
        try {
            when (val resolution = resolveTaskRemoteItem(mTask, mRclone::lookupRemote)) {
                is TaskRemoteResolution.Resolved -> startResolvedTask(resolution.remote, lease)
                is TaskRemoteResolution.Failed -> reportRemoteResolutionFailure(resolution.reason)
            }
        } finally {
            if (activeProcessLease === lease && sRcloneProcess == null) {
                lease.releaseIfUnused()
                activeProcessLease = null
            }
        }
    }

    private suspend fun prepareTaskForStart(): Boolean {
        val readyToStart =
            ConfigurationGenerationGate.withLock {
                if (!isRequestGenerationCurrent()) {
                    failureReason = FailureReason.STALE_CONFIGURATION
                    return@withLock false
                }
                !sConnectivityChanged && arePreconditionsMet() && recoverPendingInitialization()
            }
        return if (!readyToStart) {
            false
        } else if (!isPersistentTask() && !ensureEphemeralSyncTarget()) {
            if (failureReason == FailureReason.NO_FAILURE) {
                FLog.e(TAG, "Sync: ephemeral task is missing a valid structured sync target")
                log("Sync: invalid ephemeral sync target")
                failureReason = FailureReason.INVALID_SYNC_TARGET
            }
            false
        } else {
            true
        }
    }

    /**
     * Validates an ephemeral structured target. Jobs queued before the versioned
     * target existed only stored a picker/explorer path, so reconstruct the
     * conservative legacy intent when it is unambiguous. SFTP leading-slash
     * descendants could mean either home or absolute root and must be reselected.
     */
    private suspend fun ensureEphemeralSyncTarget(): Boolean {
        val storedTarget = mTask.syncTarget
        if (storedTarget != null) {
            return storedTarget.isValid() && storedTarget.remoteName == mTask.remoteId
        }
        val target = reconstructLegacySyncTarget()
        if (target != null) {
            mTask.syncTarget = target
        }
        return target != null
    }

    private suspend fun reconstructLegacySyncTarget(): SyncRemoteTarget? {
        val remoteName = mTask.remoteId
        val remotePath = mTask.remotePath
        val remoteType =
            if (remoteName.isBlank()) {
                null
            } else {
                resolveLegacyRemoteType(remoteName, remotePath)
            }
        val sftpReselection =
            remoteType == RemoteItem.SFTP &&
                SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath)
        if (sftpReselection) {
            FLog.e(
                TAG,
                "Sync: legacy ephemeral SFTP path '$remotePath' requires folder reselection",
            )
            log("Sync: remote folder requires reselection")
            failureReason = FailureReason.REMOTE_PATH_RESELECTION_REQUIRED
        }
        return if (remoteName.isBlank() || remoteType == null || sftpReselection) {
            null
        } else {
            SyncRemoteTarget
                .fromStoredPath(
                    remoteName,
                    remotePath,
                    legacyRootMode(remoteName, remotePath, remoteType),
                )?.takeIf { it.isValid() && it.remoteName == mTask.remoteId }
        }
    }

    private suspend fun resolveLegacyRemoteType(
        remoteName: String,
        remotePath: String,
    ): Int? {
        val remoteType = mTask.remoteType
        if (remoteType != 0 || !SyncRemoteTarget.legacySftpPathRequiresReselection(remotePath)) {
            return remoteType
        }
        return when (val lookup = mRclone.lookupRemote(remoteName)) {
            is RemoteLookupResult.Found -> {
                mTask.remoteType = lookup.remote.type
                lookup.remote.type
            }

            RemoteLookupResult.Missing -> {
                log("Sync: legacy remote '$remoteName' is not configured")
                failureReason = FailureReason.REMOTE_RESOLUTION_FAILED
                null
            }

            is RemoteLookupResult.Failure -> {
                log("Sync: could not resolve legacy remote '$remoteName': ${lookup.reason}")
                failureReason = FailureReason.REMOTE_RESOLUTION_FAILED
                null
            }
        }
    }

    private fun legacyRootMode(
        remoteName: String,
        remotePath: String,
        remoteType: Int,
    ): Boolean {
        val absoluteNonSftpPath =
            remoteType != RemoteItem.SFTP &&
                remotePath.startsWith("/") &&
                !remotePath.startsWith("//")
        return remotePath == "/" ||
            (absoluteNonSftpPath && remotePath.trimEnd('/') != "/$remoteName")
    }

    private suspend fun startResolvedTask(
        remoteItem: RemoteItem,
        lease: ProcessOwnershipRegistry.Lease,
    ) {
        if (!hasRequiredLocalStorage(remoteItem)) {
            return
        }
        val process = startSyncProcess(remoteItem, lease)
        if (process != null) {
            runStartedProcess(remoteItem, lease, process)
        }
    }

    private suspend fun runStartedProcess(
        remoteItem: RemoteItem,
        lease: ProcessOwnershipRegistry.Lease,
        process: Process,
    ) {
        sRcloneProcess = process
        if (!lease.attach(process)) {
            val exited = processOwnershipRegistry.destroyAndAwait(process)
            lease.recordCleanup(exited)
            failureReason = FailureReason.RCLONE_ERROR
            if (exited || !process.isProcessAlive()) {
                sRcloneProcess = null
            }
            return
        }
        if (isStopped || sConnectivityChanged) {
            val exited = processOwnershipRegistry.destroyAndAwait(process)
            lease.recordCleanup(exited)
        } else {
            watchProcess(
                process,
                destroyGraceMillis = processOwnershipRegistry.graceMillis,
                forceKiller = processOwnershipRegistry.forceKiller,
                forceWaitMillis = processOwnershipRegistry.forceWaitMillis,
                onCleanupResult = { exited -> lease.recordCleanup(exited) },
            ) {
                handleSync(process)
            }
            if (failureReason != FailureReason.STALE_CONFIGURATION) {
                // A failed sync may still have transferred some files.
                sendUploadFinishedBroadcast(remoteItem.name, mTask.remotePath)
            }
        }
    }

    private fun hasRequiredLocalStorage(remoteItem: RemoteItem): Boolean {
        if (!RclonePaths.usesManagedLocalStorage(remoteItem)) return true
        return try {
            RclonePaths.localRemotePathPrefix(remoteItem, mContext)
            true
        } catch (e: LocalStorageUnavailableException) {
            FLog.e(TAG, "Sync: local storage unavailable for '${remoteItem.name}'", e)
            log("Local storage unavailable for '${remoteItem.name}'")
            failureReason = FailureReason.LOCAL_STORAGE_UNAVAILABLE
            false
        }
    }

    private suspend fun cleanupOwnedProcess(): Boolean {
        val process = sRcloneProcess
        val lease = activeProcessLease
        if (process == null) {
            lease?.releaseIfUnused()
            if (activeProcessLease === lease) {
                activeProcessLease = null
            }
            return false
        }
        val residual = processOwnershipRegistry.settleProcess(process, lease)
        if (!residual) {
            sRcloneProcess = null
            if (activeProcessLease === lease) {
                activeProcessLease = null
            }
        }
        return residual
    }

    private fun reportRemoteResolutionFailure(reason: String) {
        FLog.e(TAG, "Sync: remote resolution failed: $reason")
        log("Remote resolution failed: $reason")
        failureReason = FailureReason.REMOTE_RESOLUTION_FAILED
    }

    private suspend fun startSyncProcess(
        remoteItem: RemoteItem,
        lease: ProcessOwnershipRegistry.Lease,
    ): Process? {
        val launch: (() -> Process?)? =
            ConfigurationGenerationGate.withLock {
                if (!isRequestGenerationCurrent()) {
                    failureReason = FailureReason.STALE_CONFIGURATION
                    return@withLock null
                }
                val taskFilter = loadTaskFilter()
                if (failureReason == FailureReason.FILTER_MISSING) return@withLock null
                val taskFilterList = taskFilter?.getFilters() ?: ArrayList()
                if (isStopped || sConnectivityChanged) return@withLock null
                val syncTarget = resolveSyncTarget(remoteItem)
                if (failureReason != FailureReason.NO_FAILURE) return@withLock null
                if (!lease.beginSpawn()) {
                    failureReason = FailureReason.STALE_CONFIGURATION
                    log("Sync: skipped spawning during configuration import")
                    return@withLock null
                }
                val spawnTarget = syncTarget
                val spawnFilters = taskFilterList
                val spawnAction: () -> Process? = {
                    spawnSyncProcess(remoteItem, spawnTarget, spawnFilters)
                }
                spawnAction
            }
        val spawn = launch ?: return null
        val process = spawn()
        if (process == null) {
            log("Sync: No Rclone Process!")
            if (failureReason == FailureReason.NO_FAILURE) {
                failureReason = FailureReason.RCLONE_ERROR
            }
        }
        return process
    }

    private suspend fun loadTaskFilter(): Filter? {
        val filterId = mTask.filterId
        val filter = filterId?.let { mRepository.getFilter(it) }
        if (filterId != null && filter == null) {
            log("Sync: Filter $filterId is unavailable")
            failureReason = FailureReason.FILTER_MISSING
        }
        return filter
    }

    private suspend fun resolveSyncTarget(remoteItem: RemoteItem): SyncRemoteTarget? =
        when {
            !isPersistentTask() -> mTask.syncTarget
            remoteItem.isRemoteType(RemoteItem.SFTP) -> resolvePersistentSftpTarget(remoteItem)
            else -> null
        }

    private fun spawnSyncProcess(
        remoteItem: RemoteItem,
        syncTarget: SyncRemoteTarget?,
        taskFilterList: ArrayList<FilterEntry>,
    ): Process? =
        if (syncTarget != null) {
            mRclone.sync(
                remoteItem,
                mTask.localPath,
                syncTarget,
                mTask.direction,
                mTask.md5sum,
                taskFilterList,
                mTask.deleteExcluded,
            )
        } else {
            mRclone.sync(
                remoteItem,
                mTask.localPath,
                mTask.remotePath,
                mTask.direction,
                mTask.md5sum,
                taskFilterList,
                mTask.deleteExcluded,
            )
        }

    private fun resolvePersistentSftpTarget(remoteItem: RemoteItem): SyncRemoteTarget? {
        val rootMode = mTask.remoteRootMode
        if (rootMode == null) {
            if (SyncRemoteTarget.legacySftpPathRequiresReselection(mTask.remotePath)) {
                FLog.e(
                    TAG,
                    "Sync: legacy SFTP path '${mTask.remotePath}' requires folder reselection",
                )
                log("Sync: remote folder requires reselection")
                failureReason = FailureReason.REMOTE_PATH_RESELECTION_REQUIRED
            }
            return null
        }
        val target =
            SyncRemoteTarget.fromStoredPath(
                remoteItem.name,
                mTask.remotePath,
                rootMode,
            )
        return if (target == null || target.remoteName != mTask.remoteId) {
            FLog.e(
                TAG,
                "Sync: invalid stored SFTP target '${mTask.remotePath}' rootMode=$rootMode",
            )
            log("Sync: invalid stored remote target")
            failureReason = FailureReason.INVALID_SYNC_TARGET
            null
        } else {
            target
        }
    }

    internal suspend fun handleSync(process: Process) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_start_sync))
        try {
            process.errorStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!ConfigurationGenerationGate.withLock { isRequestGenerationCurrent() }) {
                        failureReason = FailureReason.STALE_CONFIGURATION
                        process.destroyQuietly()
                        return
                    }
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
            if (process.awaitExitCode() == 0) {
                syncProcessExitedSuccessfully = true
            } else {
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

    internal suspend fun postSync() {
        val notificationId = System.currentTimeMillis().toInt()

        val syncSucceeded =
            failureReason == FailureReason.NO_FAILURE ||
                (syncProcessExitedSuccessfully && failureReason == FailureReason.CANCELLED)
        if (syncSucceeded) {
            val persistence =
                ConfigurationGenerationGate.withLock {
                    when {
                        !isRequestGenerationCurrent() -> {
                            failureReason = FailureReason.STALE_CONFIGURATION
                            PostSyncPersistence.STALE
                        }

                        persistCompletedBidirectionalTask() -> {
                            PostSyncPersistence.PERSISTED
                        }

                        else -> {
                            failureReason = FailureReason.INITIALIZATION_PERSISTENCE_FAILED
                            PostSyncPersistence.FAILED
                        }
                    }
                }
            when (persistence) {
                PostSyncPersistence.STALE -> {
                    resultPresenter.showCancelled(mTitle, notificationId, mTask.id)
                }

                PostSyncPersistence.PERSISTED -> {
                    resultPresenter.showSuccess(mTitle, notificationId, mTask.id)
                    followupTask(mTask.onSuccessFollowup)
                }

                PostSyncPersistence.FAILED -> {
                    showFailure(notificationId, failureReason)
                }
            }
            return
        }

        if (failureReason == FailureReason.CANCELLED) {
            resultPresenter.showCancelled(mTitle, notificationId, mTask.id)
            return
        }

        showFailure(notificationId, failureReason)
    }

    private suspend fun showFailure(
        notificationId: Int,
        reason: FailureReason,
    ) {
        if (reason == FailureReason.STALE_CONFIGURATION) {
            resultPresenter.showCancelled(mTitle, notificationId, mTask.id)
            return
        }
        val content = failureContent(reason) ?: return
        resultPresenter.showFail(mTitle, notificationId, mTask.id, content)
        if (shouldFollowUpFailure(reason)) {
            followupTask(mTask.onFailFollowup)
        }
    }

    private fun failureContent(reason: FailureReason): String? =
        when (reason) {
            FailureReason.NO_FAILURE,
            FailureReason.CANCELLED,
            FailureReason.STALE_CONFIGURATION,
            -> {
                null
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

            FailureReason.INITIALIZATION_PERSISTENCE_FAILED,
            FailureReason.REMOTE_RESOLUTION_FAILED,
            FailureReason.INVALID_SYNC_TARGET,
            -> {
                mContext.getString(R.string.operation_failed)
            }

            FailureReason.LOCAL_STORAGE_UNAVAILABLE -> {
                mContext.getString(R.string.operation_failed_local_storage_unavailable, mTitle)
            }

            FailureReason.REMOTE_PATH_RESELECTION_REQUIRED -> {
                mContext.getString(R.string.operation_failed_reselect_remote_folder)
            }

            FailureReason.TASK_DELETED -> {
                mContext.getString(R.string.operation_failed_notask)
            }

            FailureReason.FOLLOWUP_CYCLE -> {
                mContext.getString(R.string.operation_failed_followup_cycle, mTitle)
            }

            FailureReason.FILTER_MISSING -> {
                mContext.getString(R.string.operation_failed_filter_missing, mTitle)
            }

            FailureReason.PROCESS_STILL_RUNNING -> {
                mContext.getString(R.string.operation_failed_process_still_running, mTitle)
            }
        }

    private fun shouldFollowUpFailure(reason: FailureReason): Boolean =
        reason != FailureReason.FOLLOWUP_CYCLE &&
            reason != FailureReason.PROCESS_STILL_RUNNING &&
            reason != FailureReason.STALE_CONFIGURATION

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

    private enum class PostSyncPersistence {
        STALE,
        PERSISTED,
        FAILED,
    }

    private val connectivityChangeReceiver =
        ConnectivityChangeReceiver(mContext) {
            if (::mTask.isInitialized &&
                WorkerConnectivity.evaluate(
                    WifiConnectivitiyUtil.dataConnection(applicationContext),
                    mTask.wifionly,
                ) != null
            ) {
                sConnectivityChanged = true
                sRcloneProcess?.destroyQuietly()
            }
        }

    private fun isPersistentTask(): Boolean =
        inputData.keyValueMap.containsKey(TASK_ID) &&
            !inputData.keyValueMap.containsKey(TASK_EPHEMERAL)

    private fun clearPendingInitialization(
        taskId: Long,
        failureMessage: String,
    ) {
        initializationRecoveryGuard.forget(taskId)
        if (!initialSyncStore.clear(taskId)) {
            FLog.w(TAG, failureMessage)
        }
    }

    /**
     * Recovers a completed initialization whose direction transition previously
     * failed to persist, without running rclone's destructive `--resync` again.
     */
    private suspend fun recoverPendingInitialization(): Boolean {
        if (!isPersistentTask()) return true
        val outcome =
            BidirectionalSyncStateManager(
                task = mTask,
                repository = mRepository,
                store = initialSyncStore,
                recoveryGuard = initializationRecoveryGuard,
            ).recoverPendingInitialization()
        return when (outcome) {
            null,
            SyncDirectionTransition.Outcome.NotApplicable,
            SyncDirectionTransition.Outcome.Transitioned,
            SyncDirectionTransition.Outcome.DirectionChanged,
            -> {
                true
            }

            SyncDirectionTransition.Outcome.SyncIdentityChanged -> {
                FLog.w(TAG, "Task changed while resolving pending bidirectional initialization")
                failureReason = FailureReason.INITIALIZATION_PERSISTENCE_FAILED
                false
            }

            SyncDirectionTransition.Outcome.TaskDeleted -> {
                failureReason = FailureReason.TASK_DELETED
                false
            }

            is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                FLog.e(TAG, "Could not resolve completed bidirectional initialization", outcome.cause)
                failureReason = FailureReason.INITIALIZATION_PERSISTENCE_FAILED
                false
            }
        }
    }

    private suspend fun persistCompletedBidirectionalTask(): Boolean {
        if (!isPersistentTask()) return true
        val outcome =
            BidirectionalSyncStateManager(
                task = mTask,
                repository = mRepository,
                store = initialSyncStore,
                recoveryGuard = initializationRecoveryGuard,
            ).persistCompletedTask(persistentTask = true)
        return when (outcome) {
            SyncDirectionTransition.Outcome.NotApplicable,
            SyncDirectionTransition.Outcome.Transitioned,
            SyncDirectionTransition.Outcome.DirectionChanged,
            SyncDirectionTransition.Outcome.SyncIdentityChanged,
            SyncDirectionTransition.Outcome.TaskDeleted,
            -> {
                true
            }

            is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                FLog.e(TAG, "Could not persist completed bidirectional sync direction", outcome.cause)
                false
            }
        }
    }

    private suspend fun followupTask(followUpTaskID: Long?) {
        if (followUpTaskID == null || followUpTaskID == -1L) {
            return
        }
        val nextChain = SyncFollowupChain.next(followupChain, mTask.id)
        if (nextChain == null) {
            log("Blocked follow-up chain exceeding ${SyncFollowupChain.MAX_DEPTH} tasks")
            return
        }
        ConfigurationGenerationGate.withLock {
            if (!isRequestGenerationCurrent()) {
                FLog.w(TAG, "Dropping stale follow-up request after configuration change")
                return@withLock
            }
            followupScheduler(followUpTaskID, nextChain)
        }
    }
}

internal interface SyncResultPresenter {
    suspend fun showCancelled(
        title: String,
        notificationId: Int,
        taskId: Long,
    )

    suspend fun showSuccess(
        title: String,
        notificationId: Int,
        taskId: Long,
    )

    suspend fun showFail(
        title: String,
        notificationId: Int,
        taskId: Long,
        content: String,
    )
}

/**
 * Persists the one-time transition from the initial bisync direction to the
 * incremental bidirectional direction only after a successful run.
 */
internal object SyncDirectionTransition {
    sealed interface Outcome {
        data object NotApplicable : Outcome

        data object Transitioned : Outcome

        data object TaskDeleted : Outcome

        data object DirectionChanged : Outcome

        data object SyncIdentityChanged : Outcome

        data class PersistenceFailed(
            val cause: Exception,
        ) : Outcome
    }

    /**
     * Atomically transitions only `task_direction` from initial to incremental
     * when the stored row still matches the task's synchronization identity.
     * Concurrent edits to unrelated columns are preserved, and a deleted,
     * re-directed or re-configured row is reported without recreating or
     * overwriting it. Repository failures become a PersistenceFailed outcome;
     * cancellation propagates.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun transitionAfterSync(
        task: Task,
        repository: DataRepository,
        persistentTask: Boolean,
        successful: Boolean,
    ): Outcome {
        if (!successful || !persistentTask || task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            return Outcome.NotApplicable
        }
        return try {
            val updatedRows =
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = task,
                    newDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
                )
            if (updatedRows > 0) {
                task.direction = SyncDirectionObject.SYNC_BIDIRECTIONAL
                Outcome.Transitioned
            } else {
                val current = repository.getTask(task.id)
                when {
                    current == null -> {
                        Outcome.TaskDeleted
                    }

                    current.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                        task.direction = current.direction
                        Outcome.DirectionChanged
                    }

                    current.syncIdentity() != task.syncIdentity() -> {
                        Outcome.SyncIdentityChanged
                    }

                    else -> {
                        Outcome.PersistenceFailed(
                            IllegalStateException("Direction transition affected no rows"),
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.PersistenceFailed(e)
        }
    }

    suspend fun onSyncFinished(
        task: Task,
        repository: DataRepository,
        persistentTask: Boolean,
        successful: Boolean,
    ): Boolean =
        when (val outcome = transitionAfterSync(task, repository, persistentTask, successful)) {
            Outcome.Transitioned -> true
            is Outcome.PersistenceFailed -> throw outcome.cause
            else -> false
        }
}

/**
 * Remembers that a destructive initial bisync already completed when the
 * direction update could not be persisted, so a later run can repair the row
 * and continue incrementally instead of repeating `--resync`.
 */
internal interface InitialSyncCompletionStore {
    /** Returns false when the completion marker could not be durably persisted. */
    fun markCompleted(task: Task): Boolean

    fun isCompleted(task: Task): Boolean

    /** Returns false when an existing marker could not be durably removed. */
    fun clear(taskId: Long): Boolean
}

internal class SharedPreferencesInitialSyncCompletionStore(
    private val preferences: SharedPreferences,
) : InitialSyncCompletionStore {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
    )

    override fun markCompleted(task: Task): Boolean =
        commit(preferences.edit().putString(key(task.id), fingerprint(task)))

    override fun isCompleted(task: Task): Boolean {
        val stored = preferences.getString(key(task.id), null)
        return when {
            stored == null -> {
                false
            }

            stored == fingerprint(task) -> {
                true
            }

            else -> {
                // A mismatched marker must never authorize skipping initialization.
                clear(task.id)
                false
            }
        }
    }

    override fun clear(taskId: Long): Boolean =
        !preferences.contains(key(taskId)) ||
            commit(preferences.edit().remove(key(taskId)))

    // Completion markers gate destructive initial --resync runs. They must be
    // written synchronously so a failed commit can be surfaced instead of being
    // lost and silently repeating initialization on the next run.
    @SuppressLint("ApplySharedPref")
    private fun commit(editor: SharedPreferences.Editor): Boolean = editor.commit()

    private fun key(taskId: Long): String = "task_$taskId"

    private fun fingerprint(task: Task): String =
        task.syncIdentity().let { identity ->
            listOf(
                identity.remoteId,
                identity.remoteType.toString(),
                identity.remotePath,
                identity.localPath,
                identity.md5sum.toString(),
                identity.filterId?.toString().orEmpty(),
                identity.deleteExcluded.toString(),
            ).joinToString("\u0000")
        }

    private companion object {
        const val PREFERENCES_NAME = "sync_direction_transition"
    }
}

/** Coordinates post-sync direction persistence with the pending-init marker. */
internal class BidirectionalSyncStateManager(
    private val task: Task,
    private val repository: DataRepository,
    private val store: InitialSyncCompletionStore,
    private val recoveryGuard: InitializationRecoveryGuard = InitializationRecoveryGuard(),
) {
    suspend fun persistCompletedTask(persistentTask: Boolean): SyncDirectionTransition.Outcome =
        when {
            !persistentTask -> {
                SyncDirectionTransition.Outcome.NotApplicable
            }

            task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                clearStaleMarker()
            }

            else -> {
                persistInitialCompletion()
            }
        }

    private suspend fun persistInitialCompletion(): SyncDirectionTransition.Outcome {
        val markerPersisted = store.markCompleted(task)
        // Record the last-resort guard before the database transition so a process
        // death during that write cannot erase the only completion evidence.
        val guardPersisted = if (markerPersisted) true else recoveryGuard.remember(task)
        // The database transition is still authoritative for preventing a repeat
        // --resync, so attempt it even when the fallback marker write fails.
        val transitionOutcome =
            SyncDirectionTransition.transitionAfterSync(
                task = task,
                repository = repository,
                persistentTask = true,
                successful = true,
            )
        return when {
            !markerPersisted -> {
                if (transitionOutcome is SyncDirectionTransition.Outcome.PersistenceFailed) {
                    if (!guardPersisted) {
                        transitionOutcome.cause.addSuppressed(
                            IllegalStateException("Initialization recovery guard persistence failed"),
                        )
                    }
                } else {
                    recoveryGuard.forget(task.id)
                    store.clear(task.id)
                }
                persistenceFailure(
                    "Could not persist bidirectional initialization completion marker",
                    transitionOutcome,
                )
            }

            transitionOutcome is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                transitionOutcome
            }

            store.clear(task.id) -> {
                recoveryGuard.forget(task.id)
                transitionOutcome
            }

            else -> {
                recoveryGuard.forget(task.id)
                persistenceFailure(
                    "Could not clear completed bidirectional initialization marker",
                    transitionOutcome,
                )
            }
        }
    }

    suspend fun recoverPendingInitialization(): SyncDirectionTransition.Outcome? {
        val outcome: SyncDirectionTransition.Outcome? =
            when {
                task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                    recoveryGuard.forget(task.id)
                    if (store.clear(task.id)) {
                        null
                    } else {
                        persistenceFailure("Could not clear stale bidirectional initialization marker")
                    }
                }

                store.isCompleted(task) -> {
                    recoverCompletedInitialization()
                }

                else -> {
                    when (recoveryGuard.matches(task)) {
                        InitializationRecoveryGuard.Match.MATCH -> {
                            recoverCompletedInitialization()
                        }

                        InitializationRecoveryGuard.Match.READ_ERROR -> {
                            persistenceFailure(
                                "Could not read pending bidirectional initialization marker",
                            )
                        }

                        InitializationRecoveryGuard.Match.NO_MATCH -> {
                            null
                        }
                    }
                }
            }
        return outcome
    }

    private suspend fun recoverCompletedInitialization(): SyncDirectionTransition.Outcome {
        val outcome =
            SyncDirectionTransition.transitionAfterSync(
                task = task,
                repository = repository,
                persistentTask = true,
                successful = true,
            )
        return when {
            outcome is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                if (!recoveryGuard.remember(task)) {
                    persistenceFailure(
                        "Could not record pending bidirectional initialization marker",
                        outcome,
                    )
                } else {
                    outcome
                }
            }

            store.clear(task.id) -> {
                recoveryGuard.forget(task.id)
                outcome
            }

            else -> {
                recoveryGuard.forget(task.id)
                persistenceFailure(
                    "Could not clear recovered bidirectional initialization marker",
                    outcome,
                )
            }
        }
    }

    private fun clearStaleMarker(): SyncDirectionTransition.Outcome {
        recoveryGuard.forget(task.id)
        return if (store.clear(task.id)) {
            SyncDirectionTransition.Outcome.NotApplicable
        } else {
            persistenceFailure("Could not clear stale bidirectional initialization marker")
        }
    }

    private fun persistenceFailure(
        message: String,
        causeOutcome: SyncDirectionTransition.Outcome? = null,
    ): SyncDirectionTransition.Outcome.PersistenceFailed {
        val cause = IllegalStateException(message)
        if (causeOutcome is SyncDirectionTransition.Outcome.PersistenceFailed) {
            cause.addSuppressed(causeOutcome.cause)
        }
        return SyncDirectionTransition.Outcome.PersistenceFailed(cause)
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

internal sealed interface TaskRemoteResolution {
    data class Resolved(
        val remote: RemoteItem,
    ) : TaskRemoteResolution

    data class Failed(
        val reason: String,
    ) : TaskRemoteResolution
}

/**
 * Rehydrates persisted tasks with the catalog flags that are not stored in the task row.
 * Local path aliases must keep their alias target instead of receiving the managed
 * local-remote prefix from a flagless [RemoteItem]. Local tasks fail closed when the
 * catalog lookup fails, the remote is missing, or the remote changed type.
 */
@Suppress("DEPRECATION")
internal suspend fun resolveTaskRemoteItem(
    task: Task,
    lookupRemote: suspend (String) -> RemoteLookupResult,
): TaskRemoteResolution {
    val stored = RemoteItem(task.remoteId, task.remoteType, "")
    if (task.remoteType != RemoteItem.LOCAL) {
        return TaskRemoteResolution.Resolved(stored)
    }
    return when (val result = lookupRemote(task.remoteId)) {
        is RemoteLookupResult.Found -> {
            when {
                result.remote.name != task.remoteId -> {
                    TaskRemoteResolution.Failed(
                        "remote lookup returned '${result.remote.name}' for '${task.remoteId}'",
                    )
                }

                !result.remote.isRemoteType(RemoteItem.LOCAL) -> {
                    TaskRemoteResolution.Failed(
                        "remote '${task.remoteId}' is no longer a local remote",
                    )
                }

                else -> {
                    TaskRemoteResolution.Resolved(result.remote)
                }
            }
        }

        RemoteLookupResult.Missing -> {
            TaskRemoteResolution.Failed("local remote '${task.remoteId}' is not configured")
        }

        is RemoteLookupResult.Failure -> {
            TaskRemoteResolution.Failed(
                "could not resolve local remote '${task.remoteId}': ${result.reason}",
            )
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
