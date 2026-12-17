package ca.pkay.rcloneexplorer.workmanager

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.os.Build
import android.os.Parcel
import androidx.annotation.StringRes
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.notifications.prototypes.WorkerNotification
import ca.pkay.rcloneexplorer.notifications.support.StatusObject
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.SyncLog
import ca.pkay.rcloneexplorer.util.WifiConnectivitiyUtil
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.notifications.implementations.DeleteWorkerNotification
import de.felixnuesse.extract.notifications.implementations.DownloadWorkerNotification
import de.felixnuesse.extract.notifications.implementations.MoveWorkerNotification
import de.felixnuesse.extract.notifications.implementations.UploadWorkerNotification
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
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

    @Volatile private var process: Process? = null

    internal var processOwnershipRegistry: ProcessOwnershipRegistry = ProcessOwnership.registry
    internal var pendingConfigurationReconciler: suspend () -> Unit = {
        mContext.appContainer.triggerService.reconcileAfterImportLocked(emptyList())
    }

    internal val hasRetainedProcessReference: Boolean
        get() = process != null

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
                connectivityChangeReceiver.register()
                val connectionOutcome = connectionFailure()
                if (connectionOutcome != null) {
                    outcome = connectionOutcome
                } else {
                    val ownershipKey = ephemeralOwnershipKey(type, inputData)
                    val acquired = processOwnershipRegistry.acquire(ownershipKey)
                    if (acquired == null) {
                        outcome = TransferOutcome.PROCESS_STILL_RUNNING
                        log("A previous rclone process is still running for $ownershipKey")
                    } else {
                        lease = acquired
                        outcome =
                            TransferOutcome.execute(type, { isStopped }) {
                                val remote = requireNotNull(getRemoteitemFromParcel(REMOTE))
                                val file = getCurrentFile()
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
                                if (isStopped || connectivityChanged) return@execute null
                                // Revalidate and reserve the spawn under the same
                                // gate used by imports so queued work cannot launch
                                // against a replaced configuration after quiesce ends.
                                val child =
                                    ConfigurationGenerationGate.withLock {
                                        if (!isRequestGenerationCurrent()) {
                                            staleConfiguration = true
                                            return@withLock null
                                        }
                                        if (!acquired.beginSpawn()) {
                                            log("Transfer blocked while configuration import is active")
                                            return@withLock null
                                        }
                                        val rclone = mContext.appContainer.rclone

                                        fun required(key: String) = requireNotNull(inputData.getString(key))
                                        when (it) {
                                            Type.DOWNLOAD -> {
                                                rclone.downloadFile(
                                                    remote,
                                                    file,
                                                    required(DOWNLOAD_TARGETPATH).also { path ->
                                                        require(path.isNotEmpty())
                                                    },
                                                )
                                            }

                                            Type.UPLOAD -> {
                                                val stagedPath =
                                                    required(UPLOAD_FILE).also { path ->
                                                        require(path.isNotEmpty())
                                                    }
                                                val stagedFile = File(stagedPath)
                                                if (inputData.getBoolean(UPLOAD_SHARED_STAGING, false)) {
                                                    SharedUploadStaging.markActive(mContext, stagedFile)
                                                }
                                                require(stagedFile.isFile) { "Staged upload file is missing" }
                                                require(stagedFile.name == uploadNameFor(stagedPath)) {
                                                    "Staged upload file does not match its destination name"
                                                }
                                                rclone.uploadFile(
                                                    remote,
                                                    required(UPLOAD_TARGETPATH),
                                                    stagedPath,
                                                    inputData.getBoolean(UPLOAD_TARGET_START_AT_ROOT, false),
                                                )
                                            }

                                            Type.MOVE -> {
                                                rclone.moveTo(
                                                    remote,
                                                    file,
                                                    required(MOVE_TARGETPATH),
                                                    inputData.getBoolean(MOVE_TARGET_START_AT_ROOT, false),
                                                )
                                            }

                                            Type.DELETE -> {
                                                rclone.deleteItems(
                                                    remote,
                                                    file,
                                                    inputData.getBoolean(DELETE_TARGET_START_AT_ROOT, false),
                                                )
                                            }
                                        }
                                    } ?: return@execute null
                                process = child
                                if (!acquired.attach(child)) {
                                    val exited = processOwnershipRegistry.destroyAndAwait(child)
                                    acquired.recordCleanup(exited)
                                    return@execute null
                                }
                                if (isStopped || connectivityChanged) return@execute null
                                watchProcess(
                                    child,
                                    destroyGraceMillis = processOwnershipRegistry.graceMillis,
                                    forceKiller = processOwnershipRegistry.forceKiller,
                                    forceWaitMillis = processOwnershipRegistry.forceWaitMillis,
                                    onCleanupResult = { exited -> acquired.recordCleanup(exited) },
                                ) {
                                    child.errorStream.bufferedReader().useLines { lines ->
                                        for (line in lines) {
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
                                    }
                                    child.awaitExitCode()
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
            val currentProcess = process
            if (currentProcess != null) {
                processUnresolved = processOwnershipRegistry.settleProcess(currentProcess, lease)
                if (!processUnresolved) {
                    process = null
                }
            } else if (lease != null) {
                lease.releaseIfUnused()
            }
            connectivityChangeReceiver.unregister()
            if (connectivityChanged) outcome = TransferOutcome.CONNECTIVITY_CHANGED
            if (isStopped) outcome = TransferOutcome.CANCELLED
            if (staleConfiguration) outcome = TransferOutcome.CANCELLED
            if (processUnresolved) outcome = TransferOutcome.PROCESS_STILL_RUNNING
            val ownedLease = lease
            if (type == Type.UPLOAD && ownedLease != null) {
                if (processUnresolved) {
                    // The surviving process may still read this staged input.
                    ownedLease.onResolved {
                        runCatching { cleanupUploadStaging() }.onFailure {
                            log("Unable to clean up staged upload")
                        }
                    }
                } else {
                    runCatching { cleanupUploadStaging() }.onFailure {
                        log("Unable to clean up staged upload")
                    }
                }
            } else if (type == Type.UPLOAD && staleConfiguration && !processUnresolved && process == null) {
                runCatching { cleanupUploadStaging() }.onFailure {
                    log("Unable to clean up staged upload")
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

    @Suppress("TooGenericExceptionCaught")
    private suspend fun isRequestGenerationCurrent(): Boolean {
        // Always called while holding ConfigurationGenerationGate. Recover any
        // crash-interrupted import and reconcile pending trigger work, then
        // compare the queued generation. Legacy ephemeral inputs without a
        // generation key are treated as generation 0 per existing policy.
        try {
            reconcilePendingConfigurationIfNeededLocked(mContext, pendingConfigurationReconciler)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            FLog.e(tag(), "EphemeralWorker: unable to recover pending configuration generation", e)
            return false
        } catch (e: Exception) {
            FLog.e(tag(), "EphemeralWorker: unable to reconcile pending configuration work", e)
            return false
        }
        return ConfigurationGeneration.isCurrent(
            mContext,
            inputData.getLong(CONFIG_GENERATION, 0L),
        )
    }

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
        val notificationId = System.currentTimeMillis().toInt()
        val message =
            when (outcome) {
                TransferOutcome.SUCCESS -> return showSuccessNotification(notificationId)
                TransferOutcome.CANCELLED -> return showCancelledNotification(notificationId)
                TransferOutcome.CONNECTIVITY_CHANGED -> R.string.operation_failed_data_change
                TransferOutcome.NO_UNMETERED -> R.string.operation_failed_no_unmetered
                TransferOutcome.NO_CONNECTION -> R.string.operation_failed_no_connection
                TransferOutcome.FAILED -> R.string.operation_failed_unknown_rclone_error
                TransferOutcome.PROCESS_STILL_RUNNING -> R.string.operation_failed_process_still_running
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
            0,
        )
    }

    private fun showSuccessNotification(notificationId: Int) {
        // Todo: Show sync-errors in notification. Also see line 169
        // Todo: This should be context dependend on the type. It is currently not!

        var message = mNotificationManager?.generateSuccessMessage(statusObject, getCurrentFile()) ?: "error"

        mNotificationManager?.showSuccessNotification(
            mTitle,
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

        var notifyTitle = mContext.getString(R.string.operation_failed)
        if (wasCancelled) {
            notifyTitle = mContext.getString(R.string.operation_failed_cancelled)
        }
        SyncLog.error(mContext, notifyTitle, "$mTitle: $text")
        mNotificationManager?.showFailedNotification(
            mTitle,
            text,
            notificationId,
            0,
        )
    }

    private fun connectionFailure(): TransferOutcome? {
        val wifiOnly =
            mContext.appContainer.settingsStore
                .current()
                .wifiOnlyTransfers
        val connection = WifiConnectivitiyUtil.dataConnection(this.applicationContext)
        return when (WorkerConnectivity.evaluate(connection, wifiOnly)) {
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

    private fun uploadNameFor(stagedPath: String): String =
        inputData.getString(UPLOAD_NAME)?.takeIf { it.isNotEmpty() } ?: File(stagedPath).name

    private fun cleanupUploadStaging() {
        if (!inputData.getBoolean(UPLOAD_SHARED_STAGING, false)) return
        val stagedPath = inputData.getString(UPLOAD_FILE)?.takeIf { it.isNotEmpty() } ?: return
        val stagedFile = File(stagedPath)
        if (!SharedUploadStaging.deleteOwned(mContext, stagedFile)) {
            SharedUploadStaging.deleteLegacyStaged(mContext, stagedFile)
        }
        SharedUploadStaging.markInactive(mContext, stagedFile)
    }

    private fun getString(
        @StringRes resId: Int?,
    ): String =
        if (resId == null) {
            "Error"
        } else {
            mContext.getString(resId)
        }

    private val connectivityChangeReceiver =
        ConnectivityChangeReceiver(mContext) {
            if (connectionFailure() != null) {
                connectivityChanged = true
                process?.destroyQuietly()
            }
        }

    private fun getFileitemFromParcel(key: String): FileItem {
        val sourceParcelByteArray = inputData.getByteArray(key)
        if (sourceParcelByteArray == null) {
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
        if (sourceParcelByteArray == null) {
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

    private fun getCurrentFile(): FileItem =
        when (Type.valueOf(inputData.getString(EPHEMERAL_TYPE) ?: Type.DOWNLOAD.name)) {
            Type.DOWNLOAD -> {
                getFileitemFromParcel(DOWNLOAD_SOURCE)
            }

            Type.UPLOAD -> {
                val pathAndName = inputData.getString(UPLOAD_FILE) ?: ""
                val separator = pathAndName.lastIndexOf("/")
                val name =
                    inputData.getString(UPLOAD_NAME)?.takeIf { it.isNotEmpty() }
                        ?: pathAndName.substring(separator + 1)
                val path = if (separator >= 0) pathAndName.substring(0, separator + 1) else ""
                // TODO: Make this work properly! All the params are guessed!
                FileItem(
                    RemoteItem("", ""),
                    path,
                    name,
                    0L,
                    "modTime",
                    "mimeType",
                    false,
                    false,
                )
            }

            Type.MOVE -> {
                getFileitemFromParcel(MOVE_FILE)
            }

            Type.DELETE -> {
                getFileitemFromParcel(DELETE_FILE)
            }
        }
}

/**
 * Operation-scoped ownership key for ephemeral transfers: type, remote,
 * source file (when applicable), and destination/target. Uploads use the
 * destination path and name rather than the staged source path so competing
 * uploads to the same destination collide even if staged separately.
 *
 * Limitations: this is not a global filesystem lock. Different ephemeral
 * operation types (for example upload versus delete/move) and sync tasks use
 * different keys even when their remote paths overlap. Missing input fields
 * collapse to empty key components, and ownership is process-local.
 */
internal fun ephemeralOwnershipKey(
    type: Type,
    inputData: Data,
): String {
    val remote = remoteItemFromData(inputData, EphemeralWorker.REMOTE)?.name.orEmpty()
    val file =
        when (type) {
            Type.DOWNLOAD -> fileItemFromData(inputData, EphemeralWorker.DOWNLOAD_SOURCE)
            Type.UPLOAD -> null
            Type.MOVE -> fileItemFromData(inputData, EphemeralWorker.MOVE_FILE)
            Type.DELETE -> fileItemFromData(inputData, EphemeralWorker.DELETE_FILE)
        }
    val fileKey = file?.let { "${it.path}|${it.name}" }.orEmpty()
    val target =
        when (type) {
            Type.DOWNLOAD -> {
                inputData.nonEmpty(EphemeralWorker.DOWNLOAD_TARGETPATH).orEmpty()
            }

            Type.UPLOAD -> {
                val stagedPath = inputData.nonEmpty(EphemeralWorker.UPLOAD_FILE).orEmpty()
                val name =
                    inputData.nonEmpty(EphemeralWorker.UPLOAD_NAME)
                        ?: stagedPath.substringAfterLast('/')
                inputData.nonEmpty(EphemeralWorker.UPLOAD_TARGETPATH).orEmpty() + "|" + name
            }

            Type.MOVE -> {
                inputData.nonEmpty(EphemeralWorker.MOVE_TARGETPATH).orEmpty()
            }

            Type.DELETE -> {
                inputData.nonEmpty(EphemeralWorker.DELETE_TARGETPATH).orEmpty()
            }
        }
    return "ephemeral:${type.name}:$remote:$fileKey:$target"
}

internal fun contentChangedIntent(
    type: Type,
    inputData: Data,
    context: Context,
): Intent? {
    val remote = remoteItemFromData(inputData, EphemeralWorker.REMOTE)
    if (remote == null || type == Type.DOWNLOAD) return null
    val pathKey = context.getString(R.string.background_service_broadcast_data_path)
    val path2Key = context.getString(R.string.background_service_broadcast_data_path2)
    val path =
        when (type) {
            Type.UPLOAD -> {
                inputData.nonEmpty(EphemeralWorker.UPLOAD_TARGETPATH)
            }

            Type.DELETE -> {
                inputData.nonEmpty(EphemeralWorker.DELETE_TARGETPATH)
                    ?: legacyParentPath(inputData, EphemeralWorker.DELETE_FILE, remote.name)
            }

            Type.MOVE -> {
                inputData.nonEmpty(EphemeralWorker.MOVE_TARGETPATH)
            }

            Type.DOWNLOAD -> {
                null
            }
        }
    val sourcePath =
        if (type == Type.MOVE) {
            inputData.nonEmpty(EphemeralWorker.MOVE_SOURCEPATH)
                ?: legacyParentPath(inputData, EphemeralWorker.MOVE_FILE, remote.name)
        } else {
            null
        }
    return Intent().apply {
        action = context.getString(R.string.background_service_broadcast)
        putExtra(
            context.getString(R.string.background_service_broadcast_data_remote),
            remote.name,
        )
        when (type) {
            Type.UPLOAD, Type.DELETE -> {
                putExtra(pathKey, path)
            }

            Type.MOVE -> {
                putExtra(pathKey, path)
                putExtra(path2Key, sourcePath)
            }

            Type.DOWNLOAD -> {
                Unit
            }
        }
    }
}

private fun Data.nonEmpty(key: String): String? = getString(key)?.takeIf { it.isNotEmpty() }

private fun legacyParentPath(
    inputData: Data,
    key: String,
    remoteName: String,
): String? {
    val fileItem = fileItemFromData(inputData, key) ?: return null
    return parentPath(fileItem, remoteName)
}

private fun parentPath(
    fileItem: FileItem,
    remoteName: String,
): String? {
    val path = fileItem.path
    if (path.isBlank()) return null
    val parent =
        if (path.startsWith("//")) {
            val separator = path.lastIndexOf('/')
            if (separator > 1) path.substring(0, separator) else "//$remoteName"
        } else {
            // Root entries omit the remote prefix ("image.jpg", or "/image.jpg" with
            // startAtRoot), so their parent is the remote root rather than null.
            val relative = path.trimStart('/')
            val separator = relative.lastIndexOf('/')
            val parentRelative = if (separator <= 0) "" else relative.substring(0, separator)
            if (parentRelative.isEmpty()) "//$remoteName" else "//$remoteName/$parentRelative"
        }
    return parent
}

private fun fileItemFromData(
    inputData: Data,
    key: String,
): FileItem? {
    val bytes = inputData.getByteArray(key) ?: return null
    val parcel = Parcel.obtain()
    return try {
        parcel.unmarshall(bytes, 0, bytes.size)
        parcel.setDataPosition(0)
        FileItem.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}

private fun remoteItemFromData(
    inputData: Data,
    key: String,
): RemoteItem? {
    val bytes = inputData.getByteArray(key) ?: return null
    val parcel = Parcel.obtain()
    return try {
        parcel.unmarshall(bytes, 0, bytes.size)
        parcel.setDataPosition(0)
        RemoteItem.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}
