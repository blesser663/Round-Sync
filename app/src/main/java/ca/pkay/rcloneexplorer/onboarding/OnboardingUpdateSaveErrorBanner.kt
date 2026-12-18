package ca.pkay.rcloneexplorer.onboarding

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

@Composable
internal fun OnboardingUpdateSaveErrorBanner(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoundSyncBanner(
        text = stringResource(R.string.onboarding_update_save_failed),
        tone = RoundSyncBannerTone.Error,
        modifier =
            modifier
                .testTag(TAG_UPDATE_ERROR)
                .semantics { liveRegion = LiveRegionMode.Polite },
        action = {
            RoundSyncButton(
                text = stringResource(R.string.retry_failed_sync),
                onClick = onRetry,
                style = RoundSyncButtonStyle.Outlined,
                modifier = Modifier.testTag(TAG_UPDATE_RETRY),
            )
        },
    )
}
