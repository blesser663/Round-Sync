package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.rclone.RemoteOperandResolution
import ca.pkay.rcloneexplorer.rclone.RemoteOperandResolver
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Settings whose change invalidates a manual transfer approval. */
internal enum class ApprovalChange {
    TASK_DELETED,
    DIRECTION,
    LOCAL_PATH,
    REMOTE,
    REMOTE_PATH,
    SFTP_ROOT_MODE,
    EFFECTIVE_OPERAND,
    FILTER,
    MD5SUM,
    WIFI_ONLY,
    DELETE_EXCLUDED,
    FOLLOWUPS,
}

internal enum class ApprovalValidationError {
    MISSING_FILTER,
    REMOTE_PATH_RESELECTION_REQUIRED,
    INVALID_REMOTE_TARGET,
}

internal sealed interface ManualApprovalCapture {
    data class Valid(
        val approval: ManualTransferApproval,
    ) : ManualApprovalCapture

    data class Invalid(
        val error: ApprovalValidationError,
    ) : ManualApprovalCapture
}

internal data class ApprovalComparison(
    val taskDeleted: Boolean,
    val changes: List<ApprovalChange>,
) {
    val matches: Boolean
        get() = !taskDeleted && changes.isEmpty()
}

/**
 * Immutable snapshot of the exact manual transfer configuration the user
 * approved. Carried in WorkManager input data and re-verified against the
 * database immediately before execution and native launch.
 */
@Suppress("LongParameterList")
internal data class ManualTransferApproval(
    val taskId: Long,
    val taskTitle: String,
    val direction: Int,
    val localPath: String,
    val remoteId: String,
    val remoteType: Int,
    val remotePath: String,
    val remoteRootMode: Boolean?,
    val sftpOperand: String?,
    val sftpRootLabel: String?,
    val filterId: Long?,
    val filterDigest: String,
    val md5sum: Boolean,
    val wifiOnly: Boolean,
    val deleteExcluded: Boolean,
    val onSuccessFollowup: Long?,
    val onFailFollowup: Long?,
) {
    fun encode(): String =
        JSONObject()
            .put(KEY_TASK_ID, taskId)
            .put(KEY_TASK_TITLE, taskTitle)
            .put(KEY_DIRECTION, direction)
            .put(KEY_LOCAL_PATH, localPath)
            .put(KEY_REMOTE_ID, remoteId)
            .put(KEY_REMOTE_TYPE, remoteType)
            .put(KEY_REMOTE_PATH, remotePath)
            .putNullable(KEY_ROOT_MODE, remoteRootMode)
            .putNullable(KEY_SFTP_OPERAND, sftpOperand)
            .putNullable(KEY_SFTP_ROOT_LABEL, sftpRootLabel)
            .putNullable(KEY_FILTER_ID, filterId)
            .put(KEY_FILTER_DIGEST, filterDigest)
            .put(KEY_MD5SUM, md5sum)
            .put(KEY_WIFI_ONLY, wifiOnly)
            .put(KEY_DELETE_EXCLUDED, deleteExcluded)
            .putNullable(KEY_SUCCESS_FOLLOWUP, onSuccessFollowup)
            .putNullable(KEY_FAILURE_FOLLOWUP, onFailFollowup)
            .toString()

    fun compare(
        currentTask: Task?,
        currentFilter: Filter?,
    ): ApprovalComparison {
        if (currentTask == null || currentTask.id != taskId) {
            return ApprovalComparison(taskDeleted = true, changes = listOf(ApprovalChange.TASK_DELETED))
        }
        val changes = mutableListOf<ApprovalChange>()
        if (currentTask.direction != direction) changes += ApprovalChange.DIRECTION
        if (currentTask.localPath != localPath) changes += ApprovalChange.LOCAL_PATH
        changes += remoteChanges(currentTask)
        if (!sameFilter(currentTask, currentFilter)) changes += ApprovalChange.FILTER
        if (currentTask.md5sum != md5sum) changes += ApprovalChange.MD5SUM
        if (currentTask.wifionly != wifiOnly) changes += ApprovalChange.WIFI_ONLY
        if (currentTask.deleteExcluded != deleteExcluded) changes += ApprovalChange.DELETE_EXCLUDED
        if (!sameFollowups(currentTask)) changes += ApprovalChange.FOLLOWUPS
        return ApprovalComparison(taskDeleted = false, changes = changes)
    }

    private fun remoteChanges(currentTask: Task): List<ApprovalChange> {
        val changes = mutableListOf<ApprovalChange>()
        if (currentTask.remoteId != remoteId || currentTask.remoteType != remoteType) {
            changes += ApprovalChange.REMOTE
        }
        if (currentTask.remotePath != remotePath) changes += ApprovalChange.REMOTE_PATH
        if (currentTask.remoteRootMode != remoteRootMode) changes += ApprovalChange.SFTP_ROOT_MODE
        if (!sameSftpOperand(currentTask)) changes += ApprovalChange.EFFECTIVE_OPERAND
        return changes
    }

    private fun sameFollowups(task: Task): Boolean =
        task.onSuccessFollowup == onSuccessFollowup && task.onFailFollowup == onFailFollowup

    private fun sameFilter(
        currentTask: Task,
        currentFilter: Filter?,
    ): Boolean =
        if (currentTask.filterId == null) {
            filterId == null
        } else {
            filterId == currentTask.filterId &&
                currentFilter != null &&
                filterDigest(currentFilter.getFiltersRaw()) == filterDigest
        }

    private fun sameSftpOperand(currentTask: Task): Boolean {
        if (currentTask.remoteType != RemoteItem.SFTP) {
            return sftpOperand == null && sftpRootLabel == null
        }
        return when (
            val resolution =
                RemoteOperandResolver.resolveSftp(
                    currentTask.remoteId,
                    currentTask.remotePath,
                    currentTask.remoteRootMode,
                )
        ) {
            is RemoteOperandResolution.Resolved -> {
                resolution.operand == sftpOperand &&
                    resolution.rootLabel?.name == sftpRootLabel
            }

            else -> {
                false
            }
        }
    }

    companion object {
        const val INPUT_KEY = "MANUAL_APPROVAL"

        private const val KEY_TASK_ID = "taskId"
        private const val KEY_TASK_TITLE = "taskTitle"
        private const val KEY_DIRECTION = "direction"
        private const val KEY_LOCAL_PATH = "localPath"
        private const val KEY_REMOTE_ID = "remoteId"
        private const val KEY_REMOTE_TYPE = "remoteType"
        private const val KEY_REMOTE_PATH = "remotePath"
        private const val KEY_ROOT_MODE = "rootMode"
        private const val KEY_SFTP_OPERAND = "sftpOperand"
        private const val KEY_SFTP_ROOT_LABEL = "sftpRootLabel"
        private const val KEY_FILTER_ID = "filterId"
        private const val KEY_FILTER_DIGEST = "filterDigest"
        private const val KEY_MD5SUM = "md5sum"
        private const val KEY_WIFI_ONLY = "wifiOnly"
        private const val KEY_DELETE_EXCLUDED = "deleteExcluded"
        private const val KEY_SUCCESS_FOLLOWUP = "onSuccessFollowup"
        private const val KEY_FAILURE_FOLLOWUP = "onFailFollowup"

        fun capture(
            task: Task,
            filter: Filter?,
        ): ManualApprovalCapture {
            val sftpResolution =
                if (task.remoteType == RemoteItem.SFTP) {
                    RemoteOperandResolver.resolveSftp(
                        task.remoteId,
                        task.remotePath,
                        task.remoteRootMode,
                    )
                } else {
                    null
                }
            return when {
                task.filterId != null && filter == null -> {
                    ManualApprovalCapture.Invalid(ApprovalValidationError.MISSING_FILTER)
                }

                sftpResolution == RemoteOperandResolution.ReselectionRequired -> {
                    ManualApprovalCapture.Invalid(
                        ApprovalValidationError.REMOTE_PATH_RESELECTION_REQUIRED,
                    )
                }

                sftpResolution == RemoteOperandResolution.Invalid -> {
                    ManualApprovalCapture.Invalid(ApprovalValidationError.INVALID_REMOTE_TARGET)
                }

                else -> {
                    val resolved = sftpResolution as? RemoteOperandResolution.Resolved
                    ManualApprovalCapture.Valid(
                        ManualTransferApproval(
                            taskId = task.id,
                            taskTitle = task.title,
                            direction = task.direction,
                            localPath = task.localPath,
                            remoteId = task.remoteId,
                            remoteType = task.remoteType,
                            remotePath = task.remotePath,
                            remoteRootMode = task.remoteRootMode,
                            sftpOperand = resolved?.operand,
                            sftpRootLabel = resolved?.rootLabel?.name,
                            filterId = task.filterId,
                            filterDigest =
                                if (task.filterId == null) {
                                    ""
                                } else {
                                    filterDigest(filter?.getFiltersRaw().orEmpty())
                                },
                            md5sum = task.md5sum,
                            wifiOnly = task.wifionly,
                            deleteExcluded = task.deleteExcluded,
                            onSuccessFollowup = task.onSuccessFollowup,
                            onFailFollowup = task.onFailFollowup,
                        ),
                    )
                }
            }
        }

        @Suppress("TooGenericExceptionCaught", "SwallowedException")
        fun decode(raw: String?): ManualTransferApproval? {
            if (raw.isNullOrBlank()) return null
            return try {
                val json = JSONObject(raw)
                ManualTransferApproval(
                    taskId = json.getLong(KEY_TASK_ID),
                    taskTitle = json.optString(KEY_TASK_TITLE, ""),
                    direction = json.getInt(KEY_DIRECTION),
                    localPath = json.getString(KEY_LOCAL_PATH),
                    remoteId = json.getString(KEY_REMOTE_ID),
                    remoteType = json.getInt(KEY_REMOTE_TYPE),
                    remotePath = json.getString(KEY_REMOTE_PATH),
                    remoteRootMode = json.optNullableBoolean(KEY_ROOT_MODE),
                    sftpOperand = json.optNullableString(KEY_SFTP_OPERAND),
                    sftpRootLabel = json.optNullableString(KEY_SFTP_ROOT_LABEL),
                    filterId = json.optNullableLong(KEY_FILTER_ID),
                    filterDigest = json.getString(KEY_FILTER_DIGEST),
                    md5sum = json.getBoolean(KEY_MD5SUM),
                    wifiOnly = json.getBoolean(KEY_WIFI_ONLY),
                    deleteExcluded = json.getBoolean(KEY_DELETE_EXCLUDED),
                    onSuccessFollowup = json.optNullableLong(KEY_SUCCESS_FOLLOWUP),
                    onFailFollowup = json.optNullableLong(KEY_FAILURE_FOLLOWUP),
                )
            } catch (_: JSONException) {
                null
            } catch (_: ClassCastException) {
                null
            }
        }

        private fun filterDigest(raw: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }
}

private fun JSONObject.putNullable(
    key: String,
    value: Any?,
): JSONObject = if (value == null) put(key, JSONObject.NULL) else put(key, value)

private fun JSONObject.optNullableString(key: String): String? = if (!has(key) || isNull(key)) null else optString(key)

private fun JSONObject.optNullableLong(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)

private fun JSONObject.optNullableBoolean(key: String): Boolean? =
    if (!has(key) || isNull(key)) null else getBoolean(key)
