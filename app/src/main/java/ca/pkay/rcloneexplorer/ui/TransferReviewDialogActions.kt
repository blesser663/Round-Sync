package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncDialogButton

@Suppress("LongParameterList")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FirstTransferReviewDismissButton(
    showEditAction: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
) {
    if (showEditAction) {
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
}

@Suppress("LongParameterList")
@Composable
internal fun FirstTransferReviewConfirmButton(
    stale: Boolean,
    confirmEnabled: Boolean,
    validationError: Int?,
    startFailed: Boolean,
    onConfirm: () -> Unit,
    onReviewAgain: () -> Unit,
    onEdit: () -> Unit,
) {
    when {
        stale -> {
            RoundSyncDialogButton(
                text = stringResource(R.string.first_transfer_review_again),
                onClick = onReviewAgain,
            )
        }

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
                enabled = confirmEnabled,
            )
        }

        else -> {
            RoundSyncDialogButton(
                text = stringResource(R.string.first_transfer_start),
                onClick = onConfirm,
                enabled = confirmEnabled,
            )
        }
    }
}

@Suppress("LongParameterList")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ManualTransferStaleDialog(
    messageRes: Int,
    onDismiss: () -> Unit,
    onReviewAgain: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoundSyncAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.first_transfer_stale_title),
        modifier = modifier,
        text = {
            RoundSyncBanner(
                text = stringResource(messageRes),
                tone = RoundSyncBannerTone.Error,
                iconRes = R.drawable.ic_twotone_error_24,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        dismissButton = {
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
        },
        confirmButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.first_transfer_review_again),
                onClick = onReviewAgain,
            )
        },
    )
}
