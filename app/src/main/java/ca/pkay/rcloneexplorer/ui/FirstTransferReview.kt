@file:Suppress("MatchingDeclarationName")

package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.rclone.RemoteOperandResolution
import ca.pkay.rcloneexplorer.rclone.RemoteOperandResolver
import ca.pkay.rcloneexplorer.rclone.RemoteRootLabel

internal data class FirstTransferUi(
    val title: String,
    val directionLabelRes: Int,
    val sourceRemoteId: String?,
    val sourcePath: String,
    val sourceBaseRes: Int?,
    val destinationRemoteId: String?,
    val destinationPath: String,
    val destinationBaseRes: Int?,
    val riskRes: Int,
    val riskTone: RoundSyncBannerTone,
    val validationErrorRes: Int?,
    val hasFollowup: Boolean,
)

private fun sftpResolution(task: Task): RemoteOperandResolution? =
    if (task.remoteType == RemoteItem.SFTP &&
        task.remoteId.isNotBlank() &&
        task.remotePath.isNotBlank()
    ) {
        RemoteOperandResolver.resolveSftp(task.remoteId, task.remotePath, task.remoteRootMode)
    } else {
        null
    }

private fun sftpBaseRes(resolution: RemoteOperandResolution?): Int? =
    when ((resolution as? RemoteOperandResolution.Resolved)?.rootLabel) {
        RemoteRootLabel.HOME -> R.string.first_transfer_sftp_login_home
        RemoteRootLabel.FILESYSTEM_ROOT -> R.string.first_transfer_sftp_filesystem_root
        null -> null
    }

internal fun firstTransferDirectionLabelRes(direction: Int): Int =
    when (direction) {
        SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> R.string.sync_direction_local_remote

        SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> R.string.sync_direction_remote_local

        SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> R.string.sync_direction_copy_local_remote

        SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> R.string.sync_direction_copy_remote_local

        SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
        SyncDirectionObject.SYNC_BIDIRECTIONAL,
        -> R.string.first_transfer_direction_bisync

        else -> R.string.first_transfer_direction_unknown
    }

internal fun firstTransferValidationErrorRes(task: Task): Int? =
    when {
        task.localPath.isBlank() -> {
            R.string.task_data_validation_error_no_local_path
        }

        task.remotePath.isBlank() -> {
            R.string.task_data_validation_error_no_remote_path
        }

        task.remoteId.isBlank() -> {
            R.string.first_transfer_validation_missing_remote
        }

        task.direction !in
            setOf(
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
            ) -> {
            R.string.first_transfer_validation_invalid_direction
        }

        sftpResolution(task) == RemoteOperandResolution.ReselectionRequired -> {
            R.string.task_data_validation_error_reselect_remote_path
        }

        sftpResolution(task) == RemoteOperandResolution.Invalid -> {
            R.string.first_transfer_validation_invalid_remote_path
        }

        else -> {
            null
        }
    }

private fun firstTransferRisk(direction: Int): Pair<Int, RoundSyncBannerTone> =
    when (direction) {
        SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
        SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
        -> R.string.first_transfer_risk_copy to RoundSyncBannerTone.Warning

        SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
        SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
        -> R.string.first_transfer_risk_sync to RoundSyncBannerTone.Error

        SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
        SyncDirectionObject.SYNC_BIDIRECTIONAL,
        -> R.string.first_transfer_risk_bisync to RoundSyncBannerTone.Error

        else -> R.string.first_transfer_risk_unknown to RoundSyncBannerTone.Warning
    }

internal fun firstTransferUi(task: Task): FirstTransferUi {
    val row = taskRowUi(task)
    val risk = firstTransferRisk(task.direction)
    val resolution = sftpResolution(task)
    val resolvedOperand = (resolution as? RemoteOperandResolution.Resolved)?.operand
    val remoteIsSource = row.fromId != null
    val baseRes = sftpBaseRes(resolution)
    return FirstTransferUi(
        title = task.title,
        directionLabelRes = firstTransferDirectionLabelRes(task.direction),
        sourceRemoteId = row.fromId,
        sourcePath = if (remoteIsSource && resolvedOperand != null) resolvedOperand else row.fromPath,
        sourceBaseRes = if (remoteIsSource) baseRes else null,
        destinationRemoteId = row.toId,
        destinationPath = if (!remoteIsSource && resolvedOperand != null) resolvedOperand else row.toPath,
        destinationBaseRes = if (!remoteIsSource) baseRes else null,
        riskRes = risk.first,
        riskTone = risk.second,
        validationErrorRes = firstTransferValidationErrorRes(task),
        hasFollowup = listOfNotNull(task.onSuccessFollowup, task.onFailFollowup).any { it != -1L },
    )
}

@Suppress("LongParameterList")
@Composable
internal fun FirstTransferReviewDialog(
    review: FirstTransferUi,
    startFailed: Boolean = false,
    confirmEnabled: Boolean = true,
    staleMessageRes: Int? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onReviewAgain: () -> Unit = {},
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stale = staleMessageRes != null
    RoundSyncAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.first_transfer_review_title),
        modifier = modifier,
        text = {
            FirstTransferReviewBody(
                review = review,
                startFailed = startFailed,
                staleMessageRes = staleMessageRes,
            )
        },
        dismissButton = {
            FirstTransferReviewDismissButton(
                showEditAction = stale || startFailed,
                onDismiss = onDismiss,
                onEdit = onEdit,
            )
        },
        confirmButton = {
            FirstTransferReviewConfirmButton(
                stale = stale,
                confirmEnabled = confirmEnabled,
                validationError = review.validationErrorRes,
                startFailed = startFailed,
                onConfirm = onConfirm,
                onReviewAgain = onReviewAgain,
                onEdit = onEdit,
            )
        },
    )
}
