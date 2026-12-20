package ca.pkay.rcloneexplorer.sharing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal object SharingStatusTags {
    const val ROOT = "sharing_status"
    const val SCRIM = "sharing_status_scrim"
    const val PROGRESS = "sharing_status_progress"
    const val DESTINATION = "sharing_status_destination"
    const val PROGRESS_COUNT = "sharing_status_progress_count"
    const val CURRENT_FILE = "sharing_status_current_file"
    const val CANCEL = "sharing_status_cancel"
    const val ERROR = "sharing_status_error"
    const val ERROR_FILE = "sharing_status_error_file"
    const val ERROR_CLOSE = "sharing_status_error_close"
    const val ERROR_RETRY = "sharing_status_error_retry"
}

@Composable
internal fun SharingStatusOverlay(
    state: SharingStatusUiState,
    onCancel: () -> Unit,
    onCloseError: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.isVisible) return
    val modal = state.failure != null
    val focusManager = LocalFocusManager.current
    // Clear existing focus on modal entry and on first composition (restored failure),
    // but do not rerun for later updates while the modal is already showing so a focused
    // error action is not defocused.
    LaunchedEffect(modal) {
        if (modal) {
            focusManager.clearFocus(force = true)
        }
    }
    val scrimInteractionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            if (modal) {
                modifier.fillMaxSize()
            } else {
                modifier.fillMaxWidth()
            },
    ) {
        if (modal) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .testTag(SharingStatusTags.SCRIM)
                        .clickable(
                            interactionSource = scrimInteractionSource,
                            indication = null,
                            onClick = {},
                        ),
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(SharingStatusTags.ROOT)
                    .padding(horizontal = RoundSyncSpacing.PageHorizontal, vertical = RoundSyncSpacing.PageVertical),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = RoundSyncSpacing.CompactContentMaxWidth).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            ) {
                state.failure?.let { failure ->
                    ShareFailureBanner(
                        state = state,
                        failure = failure,
                        onCloseError = onCloseError,
                        onRetry = onRetry,
                    )
                }
                if (state.failure == null && (state.isPreparing || state.isQueuing)) {
                    ShareProgressCard(state = state, onCancel = onCancel)
                }
            }
        }
    }
}

@Composable
private fun ShareProgressCard(
    state: SharingStatusUiState,
    onCancel: () -> Unit,
) {
    val title =
        stringResource(
            if (state.isPreparing) {
                R.string.share_status_title_preparing
            } else {
                R.string.share_status_title_uploading
            },
        )
    RoundSyncSectionCard(
        modifier = Modifier.fillMaxWidth().testTag(SharingStatusTags.PROGRESS),
    ) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        state.destination?.let { destination ->
            Spacer(Modifier.height(RoundSyncSpacing.Small))
            ShareDestinationLine(destination)
        }
        Spacer(Modifier.height(RoundSyncSpacing.Small))
        if (state.isPreparing) {
            SharePreparingProgress(state)
        } else {
            ShareQueuingProgress(state)
        }
        ShareCancelAction(onCancel)
    }
}

@Composable
private fun SharePreparingProgress(state: SharingStatusUiState) {
    Text(
        text =
            stringResource(
                R.string.share_status_progress_count,
                state.preparedFiles,
                state.totalFiles,
            ),
        modifier = Modifier.testTag(SharingStatusTags.PROGRESS_COUNT),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    state.currentFileName?.let { name ->
        Text(
            text = stringResource(R.string.share_status_progress_current, name),
            modifier = Modifier.testTag(SharingStatusTags.CURRENT_FILE),
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
        )
    }
    if (state.totalFiles > 0) {
        val fraction = state.preparedFiles.toFloat() / state.totalFiles.toFloat()
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = RoundSyncSpacing.Small),
            color = MaterialTheme.colorScheme.primary,
            trackColor = RoundSyncTokens.colors.disabledBackground,
        )
    }
}

@Composable
private fun ShareQueuingProgress(state: SharingStatusUiState) {
    Text(
        text =
            if (state.totalFiles > 0) {
                stringResource(R.string.share_status_uploading_count, state.totalFiles)
            } else {
                stringResource(R.string.share_status_uploading_waiting)
            },
        modifier = Modifier.testTag(SharingStatusTags.PROGRESS_COUNT),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun ShareCancelAction(onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = RoundSyncSpacing.Small),
        horizontalArrangement = Arrangement.End,
    ) {
        RoundSyncButton(
            text = stringResource(R.string.cancel),
            onClick = onCancel,
            style = RoundSyncButtonStyle.Outlined,
            modifier = Modifier.testTag(SharingStatusTags.CANCEL),
        )
    }
}

@Composable
private fun ShareDestinationLine(destination: ShareDestinationSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.share_status_destination_label),
            style = MaterialTheme.typography.labelMedium,
            color = RoundSyncTokens.colors.secondaryText,
        )
        Text(
            text =
                stringResource(
                    R.string.share_status_destination_value,
                    destination.remoteDisplayName,
                    destination.path,
                ),
            modifier = Modifier.testTag(SharingStatusTags.DESTINATION),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ShareFailureBanner(
    state: SharingStatusUiState,
    failure: ShareFailure,
    onCloseError: () -> Unit,
    onRetry: () -> Unit,
) {
    val message =
        stringResource(
            when (failure) {
                ShareFailure.PermissionLost -> R.string.share_error_permission
                ShareFailure.DuplicateNames -> R.string.share_error_duplicates
                ShareFailure.CopyFailed -> R.string.share_error_copy_failed
                ShareFailure.EnqueueFailed -> R.string.share_error_enqueue_failed
                ShareFailure.PreflightFailed -> R.string.share_error_preflight_failed
            },
        )
    RoundSyncBanner(
        text = message,
        tone = RoundSyncBannerTone.Error,
        iconRes = R.drawable.ic_twotone_error_24,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(SharingStatusTags.ERROR)
                .semantics { liveRegion = LiveRegionMode.Assertive },
        action = {
            Column(verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small)) {
                state.failedFileName?.let { name ->
                    Text(
                        text = stringResource(R.string.share_error_file, name),
                        modifier = Modifier.testTag(SharingStatusTags.ERROR_FILE),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.destination?.let { ShareDestinationLine(it) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (failure == ShareFailure.PreflightFailed) {
                        RoundSyncButton(
                            text = stringResource(R.string.retry_failed_sync),
                            onClick = onRetry,
                            style = RoundSyncButtonStyle.Outlined,
                            modifier = Modifier.testTag(SharingStatusTags.ERROR_RETRY),
                        )
                    }
                    Spacer(Modifier.width(RoundSyncSpacing.Small))
                    RoundSyncButton(
                        text = stringResource(R.string.share_error_action_close),
                        onClick = onCloseError,
                        style = RoundSyncButtonStyle.Outlined,
                        modifier = Modifier.testTag(SharingStatusTags.ERROR_CLOSE),
                    )
                }
            }
        },
    )
}
