package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import androidx.annotation.StringRes
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Database.TaskFilterConfigurationGate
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
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.Random

@Suppress("LargeClass")
class SyncWorker(
    private var mContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(mContext, workerParams) {
    companion object {
        const val TASK_ID = "TASK_ID"
        const val TASK_EPHEMERAL = "TASK_EPHEMERAL"
        const val FOLLOWUP_CHAIN = "FOLLOWUP_CHAIN"
        const val MANUAL_REQUEST_ID = "MANUAL_REQUEST_ID"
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
        STALE_MANUAL_APPROVAL,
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
    internal var pendingConfigurationReconciler: suspend () -> Unit = {
        mContext.appContainer.triggerService.reconcileAfterImportLocked(emptyList())
    }
    internal var initialSyncStore: InitialSyncCompletionStore =
        SharedPreferencesInitialSyncCompletionStore(mContext)
    private val initializationRecoveryGuard = InitializationRecoveryGuard(mContext.filesDir)
    private val persistenceCoordinator =
        SyncPersistenceCoordinator(
            environment =
                object : SyncPersistenceEnvironment {
                    override fun task(): Task = mTask

                    override fun isPersistentTask(): Boolean = this@SyncWorker.isPersistentTask()

                    override fun repository(): DataRepository = mRepository

                    override fun initialSyncStore(): InitialSyncCompletionStore = this@SyncWorker.initialSyncStore
                },
            logging =
                object : SyncPersistenceLogging {
                    override fun warning(message: String) {
                        FLog.w(TAG, message)
                    }

                    override fun error(
                        message: String,
                        cause: Throwable,
                    ) {
                        FLog.e(TAG, message, cause)
                    }
                },
            recoveryGuard = initializationRecoveryGuard,
        )

    private val log2File =
        if (mContext.appContainer.settingsStore
                .current()
                .logs
        ) {
            Log2File(mContext)
        } else {
            null
        }

    @Volatile
    private var sConnectivityChanged = false

    private var activeProcessLease: ProcessOwnershipRegistry.Lease? = null
    internal var processOwnershipRegistry: ProcessOwnershipRegistry = ProcessOwnership.registry
    private val processCoordinator =
        OwnedProcessCoordinator(
            registryProvider = { processOwnershipRegistry },
            isRequestGenerationCurrent = { isRequestGenerationCurrent() },
        )
    internal val hasRetainedProcessReference: Boolean
        get() = processCoordinator.hasRetainedProcessReference
    internal var syncProcessExitedSuccessfully = false
    internal var failureReason = FailureReason.NO_FAILURE
    private val ongoingNotificationID = Random().nextInt()
    private val targetResolver =
        SyncTargetResolver(
            log = { message -> log(message) },
            logError = { message -> FLog.e(TAG, message) },
        )

    // Task
    internal lateinit var mTask: Task
    private var mTitle: String = mContext.getString(R.string.sync_service_notification_startingsync)
    private val followupChain: List<Long> = SyncFollowupChain.decode(inputData)
    private val hasManualApprovalInput: Boolean =
        inputData.keyValueMap.containsKey(ManualTransferApproval.INPUT_KEY) ||
            inputData.keyValueMap.containsKey(MANUAL_REQUEST_ID)
    private val manualApproval: ManualTransferApproval? =
        if (hasManualApprovalInput) {
            ManualTransferApproval.decode(inputData.getString(ManualTransferApproval.INPUT_KEY))
        } else {
            null
        }
    private val manualRequestId: String? =
        if (hasManualApprovalInput) inputData.getString(MANUAL_REQUEST_ID) else null

    override suspend fun doWork(): Result {
        if (!ConfigurationGenerationGate.withLock { isRequestGenerationCurrent() }) {
            FLog.w(TAG, "Rejecting stale sync request after configuration change")
            recordManualRunTerminal(FailureReason.STALE_CONFIGURATION)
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

    private sealed interface ManualApprovalCheck {
        data class Valid(
            val task: Task,
            val filter: Filter?,
        ) : ManualApprovalCheck

        data class Stale(
            val comparison: ApprovalComparison,
        ) : ManualApprovalCheck
    }

    private data class VerifiedLaunch(
        val task: Task,
        val filter: Filter?,
    )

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

    private suspend fun isRequestGenerationCurrent(): Boolean =
        WorkerConfigurationGenerationGuard.isRequestGenerationCurrentLocked(
            context = mContext,
            inputData = inputData,
            reconciler = pendingConfigurationReconciler,
            logTag = TAG,
        )

    private suspend fun runLoadedTask(): Result =
        when (val loaded = loadTaskForExecution()) {
            TaskLoad.Stale -> {
                FLog.w(TAG, "Rejecting stale sync request after configuration change")
                recordManualRunTerminal(FailureReason.STALE_CONFIGURATION)
                Result.failure()
            }

            is TaskLoad.Loaded -> {
                handleLoadedTask(loaded.task)
            }
        }

    private suspend fun handleLoadedTask(task: Task?): Result =
        when {
            task == null && hasManualApprovalInput -> {
                handleDeletedManualTask()
            }

            task == null -> {
                SyncLog.error(mContext, mTitle, getString(R.string.operation_failed_notask))
                Result.failure()
            }

            else -> {
                runLoadedTaskForTask(task)
            }
        }

    private suspend fun handleDeletedManualTask(): Result {
        val approval = manualApproval
        val taskId = approval?.taskId ?: inputData.getLong(TASK_ID, -1)
        mTask =
            Task(taskId).apply {
                title = approval?.taskTitle.orEmpty()
            }
        mTitle = mTask.title
        markManualApprovalStale(
            taskId = taskId,
            comparison =
                ApprovalComparison(
                    taskDeleted = true,
                    changes = listOf(ApprovalChange.TASK_DELETED),
                ),
        )
        return executeTask()
    }

    private suspend fun runLoadedTaskForTask(task: Task): Result {
        mTask = task
        mTitle = task.title.ifEmpty { task.remotePath }
        if (hasManualApprovalInput) {
            when (val check = verifyManualApproval(task)) {
                is ManualApprovalCheck.Stale -> {
                    markManualApprovalStale(task.id, check.comparison)
                    return executeTask()
                }

                is ManualApprovalCheck.Valid -> {
                    recordManualRunRunning(task.id)
                }
            }
        }
        if (SyncFollowupChain.contains(followupChain, task.id)) {
            failureReason = FailureReason.FOLLOWUP_CYCLE
            log("Blocked repeated follow-up task ${task.id}")
            SyncLog.error(
                mContext,
                mTitle,
                mContext.getString(R.string.operation_failed_followup_cycle, mTitle),
            )
        }
        return executeTask()
    }

    private suspend fun loadTask(): Task? =
        SyncTaskLoader.load(
            taskId =
                if (inputData.keyValueMap.containsKey(TASK_ID)) {
                    inputData.getLong(TASK_ID, -1)
                } else {
                    null
                },
            ephemeralTaskJson =
                if (inputData.keyValueMap.containsKey(TASK_EPHEMERAL)) {
                    inputData.getString(TASK_EPHEMERAL) ?: ""
                } else {
                    null
                },
            lookupTask = { id -> mRepository.getTask(id) },
            onDeserializeError = { log("Could not deserialize") },
        )

    private suspend fun verifyManualApproval(task: Task?): ManualApprovalCheck {
        val approval = manualApproval
        return when {
            approval == null || manualRequestId.isNullOrBlank() -> {
                ManualApprovalCheck.Stale(
                    ApprovalComparison(taskDeleted = task == null, changes = emptyList()),
                )
            }

            inputData.getLong(TASK_ID, -1L) != approval.taskId -> {
                ManualApprovalCheck.Stale(
                    ApprovalComparison(taskDeleted = false, changes = emptyList()),
                )
            }

            else -> {
                val filter =
                    if (task == null) {
                        null
                    } else {
                        task.filterId?.let { id -> mRepository.getFilter(id) }
                    }
                val comparison = approval.compare(task, filter)
                if (comparison.matches && task != null) {
                    ManualApprovalCheck.Valid(task, filter)
                } else {
                    ManualApprovalCheck.Stale(comparison)
                }
            }
        }
    }

    private fun markManualApprovalStale(
        taskId: Long,
        comparison: ApprovalComparison,
    ) {
        failureReason = FailureReason.STALE_MANUAL_APPROVAL
        log(
            "Blocked stale manual transfer approval for task $taskId: " +
                comparison.changes.joinToString(","),
        )
        val requestId = manualRequestId ?: return
        ManualRunStatusStore.get(mContext).updateIfCurrent(
            ManualRunStatus(
                requestId = requestId,
                taskId = taskId,
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.STALE_APPROVAL,
                reason =
                    if (comparison.taskDeleted) {
                        ApprovalChange.TASK_DELETED.name
                    } else {
                        comparison.changes.joinToString(",")
                    },
                changedFields = comparison.changes.map { it.name },
            ),
        )
    }

    private fun recordManualRunRunning(taskId: Long) {
        val requestId = manualRequestId ?: return
        val store = ManualRunStatusStore.get(mContext)
        val current = store.get(taskId)?.takeIf { it.requestId == requestId } ?: return
        store.updateIfCurrent(current.copy(phase = ManualRunPhase.RUNNING))
    }

    private fun recordManualRunTerminal(reason: FailureReason) {
        val requestId = manualRequestId.takeIf { hasManualApprovalInput }
        val taskId =
            manualApproval?.taskId
                ?: if (::mTask.isInitialized) {
                    mTask.id
                } else {
                    inputData.getLong(TASK_ID, -1L)
                }
        val store = ManualRunStatusStore.get(mContext)
        val current =
            requestId?.let { id ->
                taskId.takeIf { it >= 0L }?.let { idToCheck ->
                    store.get(idToCheck)?.takeIf { it.requestId == id }
                }
            }
        if (current != null && current.outcome != ManualRunOutcome.STALE_APPROVAL) {
            val outcome =
                when (reason) {
                    FailureReason.NO_FAILURE -> ManualRunOutcome.SUCCEEDED

                    FailureReason.CANCELLED,
                    FailureReason.STALE_CONFIGURATION,
                    -> ManualRunOutcome.CANCELLED

                    else -> ManualRunOutcome.FAILED
                }
            store.updateIfCurrent(
                current.copy(
                    phase = ManualRunPhase.TERMINAL,
                    outcome = outcome,
                    reason = reason.name.takeIf { it != FailureReason.NO_FAILURE.name },
                ),
            )
        }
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
        failureReason =
            SyncFailurePolicy.reconcile(
                current = failureReason,
                residualProcess = residualProcess,
                processExitedSuccessfully = syncProcessExitedSuccessfully,
                stopped = isStopped,
                connectivityChanged = sConnectivityChanged,
            )
        if (residualProcess) {
            log(
                "rclone process survived bounded cleanup for task " +
                    if (::mTask.isInitialized) "${mTask.id}" else "unknown",
            )
        }
    }

    internal suspend fun handleTask() {
        mTitle = mTask.title
        mNotificationManager.setCancelId(id)

        if (mTask.title == "") {
            mTitle = mTask.remotePath
        }
        if (!prepareTaskForStart()) return
        val lease = processCoordinator.acquire(syncOwnershipKey(mTask.id))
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
            if (activeProcessLease === lease && !processCoordinator.hasRetainedProcessReference) {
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
    private suspend fun ensureEphemeralSyncTarget(): Boolean =
        when (val resolution = targetResolver.ensureEphemeralTarget(mTask, mRclone::lookupRemote)) {
            is SyncTargetResolution.Ready -> {
                true
            }

            is SyncTargetResolution.Failed -> {
                if (resolution.reason == FailureReason.INVALID_SYNC_TARGET) {
                    FLog.e(TAG, "Sync: ephemeral task is missing a valid structured sync target")
                    log("Sync: invalid ephemeral sync target")
                }
                failureReason = resolution.reason
                false
            }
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
        processCoordinator.retain(process)
        val attachment = processCoordinator.attach(process, lease)
        if (!attachment.attached) {
            processCoordinator.clearRetainedIfGone(process, attachment.cleanupExited)
            failureReason = FailureReason.RCLONE_ERROR
            return
        }
        if (isStopped || sConnectivityChanged) {
            processCoordinator.cancelAndRecordCleanup(process, lease)
        } else {
            processCoordinator.watch(process, lease) {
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
        val lease = activeProcessLease
        val residual = processCoordinator.settle(lease)
        if (!residual && activeProcessLease === lease) {
            activeProcessLease = null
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
        val result =
            processCoordinator.launch(
                onStaleConfiguration = { failureReason = FailureReason.STALE_CONFIGURATION },
                spawnInsideGate = hasManualApprovalInput,
                prepare = { prepareSyncLaunch(remoteItem, lease) },
            )
        return when (result) {
            OwnedProcessCoordinator.LaunchResult.Skipped -> {
                null
            }

            is OwnedProcessCoordinator.LaunchResult.Spawned -> {
                val process = result.process
                if (process == null) {
                    log("Sync: No Rclone Process!")
                    if (failureReason == FailureReason.NO_FAILURE) {
                        failureReason = FailureReason.RCLONE_ERROR
                    }
                }
                process
            }
        }
    }

    private suspend fun verifiedLaunchSettings(): VerifiedLaunch? {
        if (!hasManualApprovalInput) {
            return VerifiedLaunch(mTask, loadTaskFilter())
        }
        return TaskFilterConfigurationGate.withLock { verifyManualLaunchLocked() }
    }

    private suspend fun verifyManualLaunchLocked(): VerifiedLaunch? {
        val approvalTaskId = manualApproval?.taskId ?: if (::mTask.isInitialized) mTask.id else -1L
        return when (val check = verifyManualApproval(mRepository.getTask(approvalTaskId))) {
            is ManualApprovalCheck.Stale -> {
                markManualApprovalStale(approvalTaskId, check.comparison)
                null
            }

            is ManualApprovalCheck.Valid -> {
                VerifiedLaunch(check.task, check.filter)
            }
        }
    }

    private fun shouldSkipLaunch(): Boolean {
        if (failureReason == FailureReason.FILTER_MISSING ||
            failureReason == FailureReason.STALE_MANUAL_APPROVAL
        ) {
            return true
        }
        return isStopped || sConnectivityChanged
    }

    private suspend fun prepareSyncLaunch(
        remoteItem: RemoteItem,
        lease: ProcessOwnershipRegistry.Lease,
    ): (suspend () -> Process?)? {
        val launch = verifiedLaunchSettings()
        if (launch == null || shouldSkipLaunch()) return null
        val taskFilterList = launch.filter?.getFilters() ?: ArrayList<FilterEntry>()
        return when (
            val resolution =
                targetResolver.resolveLaunchTarget(
                    task = launch.task,
                    remoteItem = remoteItem,
                    isPersistentTask = isPersistentTask(),
                )
        ) {
            is SyncTargetResolution.Ready -> {
                prepareSpawn(remoteItem, launch.task, resolution, taskFilterList, lease)
            }

            is SyncTargetResolution.Failed -> {
                failureReason = resolution.reason
                null
            }
        }
    }

    private fun prepareSpawn(
        remoteItem: RemoteItem,
        launchTask: Task,
        resolution: SyncTargetResolution.Ready,
        taskFilterList: ArrayList<FilterEntry>,
        lease: ProcessOwnershipRegistry.Lease,
    ): (suspend () -> Process?)? =
        when {
            failureReason != FailureReason.NO_FAILURE -> {
                null
            }

            !lease.beginSpawn() -> {
                failureReason = FailureReason.STALE_CONFIGURATION
                log("Sync: skipped spawning during configuration import")
                null
            }

            hasManualApprovalInput -> {
                { spawnVerifiedManualProcess(remoteItem) }
            }

            else -> {
                val spawnTarget = resolution.target
                { spawnSyncProcess(remoteItem, launchTask, spawnTarget, taskFilterList) }
            }
        }

    /**
     * Re-verifies the reviewed settings under the task/filter gate while
     * spawning (inside the configuration gate), so an edit committed after
     * pre-launch preparation cannot launch the previously inspected values.
     */
    private suspend fun spawnVerifiedManualProcess(remoteItem: RemoteItem): Process? =
        TaskFilterConfigurationGate.withLock {
            val launch = verifyManualLaunchLocked()
            if (launch == null || shouldSkipLaunch()) {
                null
            } else {
                when (
                    val resolution =
                        targetResolver.resolveLaunchTarget(
                            task = launch.task,
                            remoteItem = remoteItem,
                            isPersistentTask = isPersistentTask(),
                        )
                ) {
                    is SyncTargetResolution.Ready -> {
                        spawnSyncProcess(
                            remoteItem,
                            launch.task,
                            resolution.target,
                            launch.filter?.getFilters() ?: ArrayList(),
                        )
                    }

                    is SyncTargetResolution.Failed -> {
                        failureReason = resolution.reason
                        null
                    }
                }
            }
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

    private fun spawnSyncProcess(
        remoteItem: RemoteItem,
        launchTask: Task,
        syncTarget: SyncRemoteTarget?,
        taskFilterList: ArrayList<FilterEntry>,
    ): Process? =
        if (syncTarget != null) {
            mRclone.sync(
                remoteItem,
                launchTask.localPath,
                syncTarget,
                launchTask.direction,
                launchTask.md5sum,
                taskFilterList,
                launchTask.deleteExcluded,
            )
        } else {
            mRclone.sync(
                remoteItem,
                launchTask.localPath,
                launchTask.remotePath,
                launchTask.direction,
                launchTask.md5sum,
                taskFilterList,
                launchTask.deleteExcluded,
            )
        }

    internal suspend fun handleSync(process: Process) {
        SyncLog.info(mContext, mTitle, mContext.getString(R.string.operation_start_sync))
        val observer =
            object : SyncOutputObserver {
                override suspend fun isRequestGenerationCurrent(): Boolean =
                    ConfigurationGenerationGate.withLock {
                        this@SyncWorker.isRequestGenerationCurrent()
                    }

                override fun onStaleConfiguration() {
                    failureReason = FailureReason.STALE_CONFIGURATION
                }

                override fun destroyProcess() {
                    process.destroyQuietly()
                }

                override suspend fun onProgress(record: JSONObject) {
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
                }

                override suspend fun awaitExitCode(): Int = process.awaitExitCode()
            }
        val logging =
            object : SyncOutputLogging {
                override fun rawLine(line: String) {
                    log2File?.log(line)
                }

                override fun malformed(
                    line: String,
                    error: Throwable,
                ) {
                    log2File?.log(line)
                    FLog.e(TAG, "Could not parse rclone output", error)
                }

                override fun readFailure(error: IOException) {
                    FLog.e(TAG, "Could not read rclone output", error)
                }

                override fun interrupted(error: InterruptedException) {
                    FLog.e(TAG, "Interrupted while waiting for rclone", error)
                }
            }
        when (SyncOutputCoordinator(observer, logging).watch(process.errorStream)) {
            SyncOutputResult.ExitedSuccessfully -> {
                syncProcessExitedSuccessfully = true
            }

            SyncOutputResult.ExitedWithFailure,
            SyncOutputResult.ReadFailed,
            -> {
                failureReason = FailureReason.RCLONE_ERROR
            }

            SyncOutputResult.StaleConfiguration -> {
                Unit
            }

            SyncOutputResult.Interrupted -> {
                failureReason = FailureReason.CANCELLED
            }
        }
    }

    internal suspend fun postSync() {
        val task = mTask
        val handler =
            SyncOutcomeHandler(
                task =
                    SyncOutcomeTask(
                        taskId = task.id,
                        title = mTitle,
                        followupChain = followupChain,
                        successFollowup = task.onSuccessFollowup,
                        failureFollowup = task.onFailFollowup,
                    ),
                presenter = resultPresenter,
                scheduleFollowup = { taskId, chain -> followupScheduler(taskId, chain) },
                formatter =
                    object : SyncOutcomeFormatter {
                        override fun failureContent(reason: FailureReason): String? =
                            this@SyncWorker.failureContent(reason)

                        override fun log(message: String) {
                            this@SyncWorker.log(message)
                        }

                        override fun logWarning(message: String) {
                            FLog.w(TAG, message)
                        }
                    },
            )
        val worker = this
        val runtime =
            object : SyncPostSyncRuntime {
                override fun nextNotificationId(): Int = System.currentTimeMillis().toInt()

                override suspend fun isRequestGenerationCurrent(): Boolean = worker.isRequestGenerationCurrent()

                override suspend fun persistCompletedTask(): Boolean = worker.persistCompletedBidirectionalTask()

                override fun updateFailureReason(reason: FailureReason) {
                    failureReason = reason
                }
            }
        failureReason =
            handler.postSync(
                initialReason = failureReason,
                processExitedSuccessfully = syncProcessExitedSuccessfully,
                runtime = runtime,
            )
        recordManualRunTerminal(failureReason)
    }

    private fun failureContent(reason: FailureReason): String? =
        SyncFailurePolicy.failureMessage(reason)?.let { message ->
            if (message.formatTitle) {
                mContext.getString(message.resId, mTitle)
            } else {
                mContext.getString(message.resId)
            }
        }

    private fun wifiOnlyRequired(): Boolean =
        mTask.wifionly ||
            mContext.appContainer.settingsStore
                .current()
                .wifiOnlyTransfers

    private fun connectionPreconditionFailure(): ConnectionFailure? =
        WorkerConnectivity.evaluate(
            connection = WifiConnectivitiyUtil.dataConnection(applicationContext),
            wifiOnly = wifiOnlyRequired(),
            requiresNetwork = WorkerConnectivity.requiresNetwork(mTask.remoteType),
        )

    private fun arePreconditionsMet(): Boolean =
        when (connectionPreconditionFailure()) {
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
            if (::mTask.isInitialized && connectionPreconditionFailure() != null) {
                sConnectivityChanged = true
                processCoordinator.retainedProcessOrNull?.destroyQuietly()
            }
        }

    private fun isPersistentTask(): Boolean =
        inputData.keyValueMap.containsKey(TASK_ID) &&
            !inputData.keyValueMap.containsKey(TASK_EPHEMERAL)

    private fun clearPendingInitialization(
        taskId: Long,
        failureMessage: String,
    ) {
        persistenceCoordinator.clearPendingInitialization(taskId, failureMessage)
    }

    /**
     * Recovers a completed initialization whose direction transition previously
     * failed to persist, without running rclone's destructive `--resync` again.
     */
    private suspend fun recoverPendingInitialization(): Boolean {
        val failure = persistenceCoordinator.recoverPendingInitialization() ?: return true
        failureReason = failure
        return false
    }

    private suspend fun persistCompletedBidirectionalTask(): Boolean =
        persistenceCoordinator.persistCompletedBidirectionalTask()
}
