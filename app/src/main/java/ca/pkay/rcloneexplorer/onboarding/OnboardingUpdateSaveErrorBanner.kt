package ca.pkay.rcloneexplorer.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnboardingUpdateSaveErrorBanner(
    onRetry: () -> Unit,
    onKeepSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoundSyncBanner(
        text = stringResource(R.string.onboarding_update_save_failed),
        tone = RoundSyncBannerTone.Error,
        iconRes = R.drawable.ic_twotone_error_24,
        modifier =
            modifier
                .testTag(TAG_UPDATE_ERROR)
                .semantics { liveRegion = LiveRegionMode.Polite },
        action = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            ) {
                RoundSyncButton(
                    text = stringResource(R.string.retry_failed_sync),
                    onClick = onRetry,
                    style = RoundSyncButtonStyle.Outlined,
                    modifier = Modifier.testTag(TAG_UPDATE_RETRY),
                )
                RoundSyncButton(
                    text = stringResource(R.string.onboarding_update_keep_saved),
                    onClick = onKeepSaved,
                    style = RoundSyncButtonStyle.Outlined,
                    modifier = Modifier.testTag(TAG_UPDATE_KEEP_SAVED),
                )
            }
        },
    )
}
