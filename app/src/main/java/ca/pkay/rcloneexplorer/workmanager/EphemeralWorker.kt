package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.os.Build
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.notifications.prototypes.WorkerNotification
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.json.JSONObject
import kotlin.random.Random

class EphemeralWorker(
    private var mContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(mContext, workerParams) {
    companion object {
        const val EPHEMERAL_TYPE = "TASK_EPHEMERAL_TYPE"
        const val REMOTE = "REMOTE"
        const val CONFIG_GENERATION = ConfigurationGeneration.REQUEST_KEY

        const val DOWNLOAD_TARGETPATH = "DOWNLOAD_TARGETPATH"
        const val DOWNLOAD_SOURCE = "DOWNLOAD_SOURCE"

        const val UPLOAD_FILE = "UPLOAD_FILE"
        const val UPLOAD_TARGETPATH = "UPLOAD_TARGETPATH"
        const val UPLOAD_NAME = "UPLOAD_NAME"
        const val UPLOAD_SHARED_STAGING = "UPLOAD_SHARED_STAGING"
        const val UPLOAD_TARGET_START_AT_ROOT = "UPLOAD_TARGET_START_AT_ROOT"

        const val MOVE_FILE = "MOVE_FILE"
        const val MOVE_TARGETPATH = "MOVE_TARGETPATH"
        const val MOVE_SOURCEPATH = "MOVE_SOURCEPATH"
        const val MOVE_TARGET_START_AT_ROOT = "MOVE_TARGET_START_AT_ROOT"

        const val DELETE_FILE = "DELETE_FILE"
        const val DELETE_TARGETPATH = "DELETE_TARGETPATH"
        const val DELETE_TARGET_START_AT_ROOT = "DELETE_TARGET_START_AT_ROOT"
    }

    private var mNotificationManager: WorkerNotification? = null
    private val statusObject = StatusObject(mContext)
    private val ongoingNotificationID = Random.nextInt(1, Int.MAX_VALUE)
    private var mTitle = ""

    internal var processOwnershipRegistry: ProcessOwnershipRegistry = ProcessOwnership.registry
    internal var pendingConfigurationReconciler: suspend () -> Unit = {
        mContext.appContainer.triggerService.reconcileAfterImportLocked(emptyList())
    }
    private val processCoordinator =
        OwnedProcessCoordinator(
            registryProvider = { processOwnershipRegistry },
            isRequestGenerationCurrent = { isRequestGenerationCurrent() },
        )
    private val transferPlanner =
        EphemeralTransferPlanner(mContext, inputData) { message -> log(message) }

    internal val hasRetainedProcessReference: Boolean
        get() = processCoordinator.hasRetainedProcessReference

    @Volatile private var connectivityChanged = false

    override suspend fun doWork(): Result {
        val type =
            Type.values().firstOrNull { it.name == inputData.getString(EPHEMERAL_TYPE) }
                ?: return Result.failure()
        val manager = prepareNotificationManager(type)
        manager.setCancelId(id)
        mNotificationManager = manager
        mTitle = manager.initialTitle
        var outcome = TransferOutcome.FAILED
        var lease: ProcessOwnershipRegistry.Lease? = null
        var processUnresolved = false
        var staleConfiguration = false
        try {
            // Import holds ConfigurationGenerationGate through commit, quiesce
            // and generation advance. Validate before touching live state and
            // make the recovered generation visible before accepting the work.
            if (!ConfigurationGenerationGate.withLock { isRequestGenerationCurrent() }) {
                staleConfiguration = true
                outcome = TransferOutcome.CANCELLED
                log("Transfer rejected after configuration change")
            } else {
                when (val admission = admitTransfer(type)) {
                    is TransferAdmission.Finished -> {
                        outcome = admission.outcome
                    }

                    is TransferAdmission.Ready -> {
                        val acquired = admission.lease
                        lease = acquired
                        outcome =
                            TransferOutcome.execute(type, { isStopped }) {
                                executeTransfer(type, manager, acquired) {
                                    staleConfiguration = true
                                }
                            }
                    }
                }
            }
        } catch (e: CancellationException) {
            outcome = TransferOutcome.CANCELLED
            throw e
        } catch (_: RuntimeException) {
            log("Transfer setup failed")
        } finally {
            processUnresolved = processCoordinator.settle(lease)
            connectivityChangeReceiver.unregister()
            outcome =
                EphemeralOutcomePolicy.settleOutcome(
                    initial = outcome,
                    connectivityChanged = connectivityChanged,
                    stopped = isStopped,
                    staleConfiguration = staleConfiguration,
                    processUnresolved = processUnresolved,
                )
            when (
                EphemeralOutcomePolicy.uploadStagingCleanup(
                    isUpload = type == Type.UPLOAD,
                    hasLease = lease != null,
                    staleConfiguration = staleConfiguration,
                    processUnresolved = processUnresolved,
                )
            ) {
                EphemeralOutcomePolicy.UploadStagingCleanup.NONE -> {
                    Unit
                }

                EphemeralOutcomePolicy.UploadStagingCleanup.NOW -> {
                    runCatching { transferPlanner.cleanupUploadStaging() }.onFailure {
                        log("Unable to clean up staged upload")
                    }
                }

                EphemeralOutcomePolicy.UploadStagingCleanup.WHEN_LEASE_RESOLVED -> {
                    // The surviving process may still read this staged input.
                    lease?.onResolved {
                        runCatching { transferPlanner.cleanupUploadStaging() }.onFailure {
                            log("Unable to clean up staged upload")
                        }
                    }
                }
            }
            // Only the worker thread completes notifications, including after onStopped.
            runCatching { manager.cancelSyncNotification(ongoingNotificationID) }
            runCatching { postSync(outcome) }.onFailure { log("Unable to post completion") }
            if (outcome == TransferOutcome.SUCCESS) {
                runCatching { notifyContentChanged(type) }.onFailure {
                    log("Unable to announce transfer completion")
                }
            }
        }
        return if (outcome == TransferOutcome.SUCCESS) Result.success() else Result.failure()
    }

    private sealed interface TransferAdmission {
        data class Ready(
            val lease: ProcessOwnershipRegistry.Lease,
        ) : TransferAdmission

        data class Finished(
            val outcome: TransferOutcome,
        ) : TransferAdmission
    }

    private suspend fun admitTransfer(type: Type): TransferAdmission {
        connectivityChangeReceiver.register()
        val connectionOutcome = connectionFailure()
        return if (connectionOutcome != null) {
            TransferAdmission.Finished(connectionOutcome)
        } else {
            val ownershipKey = ephemeralOwnershipKey(type, inputData)
            val acquired = processCoordinator.acquire(ownershipKey)
            if (acquired == null) {
                log("A previous rclone process is still running for $ownershipKey")
                TransferAdmission.Finished(TransferOutcome.PROCESS_STILL_RUNNING)
            } else {
                TransferAdmission.Ready(acquired)
            }
        }
    }

    private suspend fun executeTransfer(
        type: Type,
        manager: WorkerNotification,
        acquired: ProcessOwnershipRegistry.Lease,
        markStaleConfiguration: () -> Unit,
    ): Int? {
        val remote = requireNotNull(transferPlanner.remote())
        val file = transferPlanner.currentFile()
        val initial =
            requireNotNull(
                manager.updateNotification(
                    mTitle,
                    mTitle,
                    arrayListOf(),
                    0,
                    ongoingNotificationID,
                ),
            )
        promote(initial)
        return if (isStopped || connectivityChanged) {
            null
        } else {
            startAndWatchTransfer(manager, acquired) {
                spawnTransferProcess(type, remote, file, acquired, markStaleConfiguration)
            }
        }
    }

    private suspend fun startAndWatchTransfer(
        manager: WorkerNotification,
        acquired: ProcessOwnershipRegistry.Lease,
        spawn: suspend () -> Process?,
    ): Int? {
        val child = spawn() ?: return null
        processCoordinator.retain(child)
        val attachment = processCoordinator.attach(child, acquired)
        return when {
            !attachment.attached -> {
                null
            }

            isStopped || connectivityChanged -> {
                null
            }

            else -> {
                processCoordinator.watch(child, acquired) {
                    watchTransferProcess(manager, child)
                }
            }
        }
    }

    private suspend fun spawnTransferProcess(
        type: Type,
        remote: RemoteItem,
        file: FileItem,
        acquired: ProcessOwnershipRegistry.Lease,
        markStaleConfiguration: () -> Unit,
    ): Process? =
        when (
            val launch =
                processCoordinator.launch(
                    onStaleConfiguration = markStaleConfiguration,
                    prepare = prepare@{
                        if (!acquired.beginSpawn()) {
                            log("Transfer blocked while configuration import is active")
                            return@prepare null
                        }
                        val action =
                            transferPlanner.buildLaunch(
                                type,
                                remote,
                                file,
                                mContext.appContainer.rclone,
                            )
                        return@prepare { action() }
                    },
                )
        ) {
            OwnedProcessCoordinator.LaunchResult.Skipped -> {
                null
            }

            is OwnedProcessCoordinator.LaunchResult.Spawned -> {
                launch.process
            }
        }

    private suspend fun watchTransferProcess(
        manager: WorkerNotification,
        child: Process,
    ): Int {
        child.errorStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                handleProgressLine(manager, line)
            }
        }
        return child.awaitExitCode()
    }

    private suspend fun handleProgressLine(
        manager: WorkerNotification,
        line: String,
    ) {
        try {
            val entry = JSONObject(line)
            if (entry.getString("level") in listOf("warning", "error")) {
                statusObject.parseLoglineToStatusObject(entry)
            }
            val notification =
                manager.updateNotification(
                    mTitle,
                    statusObject.notificationContent,
                    statusObject.notificationBigText,
                    statusObject.notificationPercent,
                    ongoingNotificationID,
                )
            if (notification != null) promote(notification)
        } catch (_: JSONException) {
            log("Ignoring malformed progress record")
        }
    }

    private suspend fun isRequestGenerationCurrent(): Boolean =
        WorkerConfigurationGenerationGuard.isRequestGenerationCurrentLocked(
            context = mContext,
            inputData = inputData,
            reconciler = pendingConfigurationReconciler,
            logTag = tag(),
            logPrefix = "EphemeralWorker: ",
        )

    private fun notifyContentChanged(type: Type) {
        val intent = contentChangedIntent(type, inputData, mContext) ?: return
        LocalBroadcastManager.getInstance(mContext).sendBroadcast(intent)
    }

    fun prepareNotificationManager(type: Type): WorkerNotification =
        when (type) {
            Type.DOWNLOAD -> DownloadWorkerNotification(mContext)
            Type.UPLOAD -> UploadWorkerNotification(mContext)
            Type.DELETE -> DeleteWorkerNotification(mContext)
            Type.MOVE -> MoveWorkerNotification(mContext)
        }

    private fun postSync(outcome: TransferOutcome) {
        EphemeralResultHandler(
            context = mContext,
            title = mTitle,
            notificationManager = mNotificationManager,
            statusObject = statusObject,
        ).postSync(outcome) { transferPlanner.currentFile() }
    }

    private fun connectionFailure(): TransferOutcome? {
        val wifiOnly =
            mContext.appContainer.settingsStore
                .current()
                .wifiOnlyTransfers
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        return when (
            WorkerConnectivity.evaluate(
                connection = connection,
                wifiOnly = wifiOnly,
                requiresNetwork = WorkerConnectivity.requiresNetwork(transferPlanner.remote()),
            )
        ) {
            ConnectionFailure.NO_UNMETERED -> TransferOutcome.NO_UNMETERED
            ConnectionFailure.NO_CONNECTION -> TransferOutcome.NO_CONNECTION
            null -> null
        }
    }

    private suspend fun promote(notification: Notification) {
        setForeground(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(ongoingNotificationID, notification, FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                ForegroundInfo(ongoingNotificationID, notification)
            },
        )
    }

    private fun log(message: String) {
        FLog.e(tag(), "EphemeralWorker: $message")
    }

    private val connectivityChangeReceiver =
        ConnectivityChangeReceiver(mContext) {
            if (connectionFailure() != null) {
                connectivityChanged = true
                processCoordinator.retainedProcessOrNull?.destroyQuietly()
            }
        }
}
