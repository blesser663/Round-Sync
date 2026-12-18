package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

@Composable
internal fun RemoteListLoadError(onRetry: () -> Unit) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(RoundSyncSpacing.PageHorizontal),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.error_getting_remotes),
            iconRes = R.drawable.ic_twotone_error_24,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .semantics { liveRegion = LiveRegionMode.Polite },
            action = {
                RoundSyncButton(
                    text = stringResource(R.string.retry_failed_sync),
                    onClick = onRetry,
                )
            },
        )
    }
}
