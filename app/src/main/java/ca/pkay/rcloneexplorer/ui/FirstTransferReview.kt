@file:Suppress("MatchingDeclarationName")

package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncDialogButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal data class FirstTransferUi(
    val title: String,
    val directionLabelRes: Int,
    val sourceRemoteId: String?,
    val sourcePath: String,
    val destinationRemoteId: String?,
    val destinationPath: String,
    val riskRes: Int,
    val riskTone: RoundSyncBannerTone,
    val validationErrorRes: Int?,
)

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
        task.localPath.isBlank() -> R.string.task_data_validation_error_no_local_path

        task.remotePath.isBlank() -> R.string.task_data_validation_error_no_remote_path

        task.remoteId.isBlank() -> R.string.first_transfer_validation_missing_remote

        task.direction !in
            setOf(
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
            ) -> R.string.first_transfer_validation_invalid_direction

        else -> null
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
    return FirstTransferUi(
        title = task.title,
        directionLabelRes = firstTransferDirectionLabelRes(task.direction),
        sourceRemoteId = row.fromId,
        sourcePath = row.fromPath,
        destinationRemoteId = row.toId,
        destinationPath = row.toPath,
        riskRes = risk.first,
        riskTone = risk.second,
        validationErrorRes = firstTransferValidationErrorRes(task),
    )
}

@Suppress("LongParameterList")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FirstTransferReviewDialog(
    review: FirstTransferUi,
    startFailed: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val validationError = review.validationErrorRes
    RoundSyncAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.first_transfer_review_title),
        modifier = modifier,
        text = {
            FirstTransferReviewBody(
                review = review,
                startFailed = startFailed,
            )
        },
        dismissButton = {
            if (startFailed) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoundSyncDialogButton(
                        text = stringResource(R.string.cancel),
                        onClick = onDismiss,
                        primary = false,
                    )
                    RoundSyncDialogButton(
                        text = stringResource(R.string.first_transfer_edit_task),
                        onClick = onEdit,
                        primary = false,
                    )
                }
            } else {
                RoundSyncDialogButton(
                    text = stringResource(R.string.cancel),
                    onClick = onDismiss,
                    primary = false,
                )
            }
        },
        confirmButton = {
            when {
                validationError != null -> {
                    RoundSyncDialogButton(
                        text = stringResource(R.string.first_transfer_edit_task),
                        onClick = onEdit,
                    )
                }

                startFailed -> {
                    RoundSyncDialogButton(
                        text = stringResource(R.string.first_transfer_retry),
                        onClick = onConfirm,
                    )
                }

                else -> {
                    RoundSyncDialogButton(
                        text = stringResource(R.string.first_transfer_start),
                        onClick = onConfirm,
                    )
                }
            }
        },
    )
}

@Composable
private fun FirstTransferReviewBody(
    review: FirstTransferUi,
    startFailed: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (startFailed) {
            RoundSyncBanner(
                text = stringResource(R.string.first_transfer_start_failed),
                tone = RoundSyncBannerTone.Error,
                iconRes = R.drawable.ic_twotone_error_24,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        ReviewHeading(review.title)
        TransferEndpoint(
            label = stringResource(R.string.first_transfer_label_source),
            remoteId = review.sourceRemoteId,
            path = review.sourcePath,
        )
        TransferEndpoint(
            label = stringResource(R.string.first_transfer_label_destination),
            remoteId = review.destinationRemoteId,
            path = review.destinationPath,
        )
        DirectionAndRiskSection(review)
        review.validationErrorRes?.let { errorRes ->
            RoundSyncBanner(
                text = stringResource(errorRes),
                tone = RoundSyncBannerTone.Error,
                iconRes = R.drawable.ic_twotone_error_24,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun ReviewHeading(title: String) {
    Text(
        text = title.ifBlank { stringResource(R.string.first_transfer_untitled_task) },
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun DirectionAndRiskSection(review: FirstTransferUi) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.first_transfer_label_direction),
            style = MaterialTheme.typography.labelMedium,
            color = RoundSyncTokens.colors.secondaryText,
        )
        Text(
            text = stringResource(review.directionLabelRes),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.first_transfer_risk_label),
            style = MaterialTheme.typography.labelMedium,
            color = RoundSyncTokens.colors.secondaryText,
        )
        RoundSyncBanner(
            text = stringResource(review.riskRes),
            tone = review.riskTone,
            iconRes =
                if (review.riskTone == RoundSyncBannerTone.Error) {
                    R.drawable.ic_twotone_error_24
                } else {
                    R.drawable.ic_twotone_info_24
                },
        )
    }
}

@Composable
private fun TransferEndpoint(
    label: String,
    remoteId: String?,
    path: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
            )
            Spacer(Modifier.height(2.dp))
            if (remoteId != null) {
                Text(
                    text = remoteId,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = path.ifBlank { stringResource(R.string.first_transfer_path_not_set) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
