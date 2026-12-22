package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun FirstTransferReviewBody(
    review: FirstTransferUi,
    startFailed: Boolean,
    staleMessageRes: Int?,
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
        if (staleMessageRes != null) {
            RoundSyncBanner(
                text = stringResource(staleMessageRes),
                tone = RoundSyncBannerTone.Error,
                iconRes = R.drawable.ic_twotone_error_24,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        ReviewHeading(review.title)
        TransferEndpoint(
            label = stringResource(R.string.first_transfer_label_source),
            remoteId = review.sourceRemoteId,
            baseRes = review.sourceBaseRes,
            path = review.sourcePath,
        )
        TransferEndpoint(
            label = stringResource(R.string.first_transfer_label_destination),
            remoteId = review.destinationRemoteId,
            baseRes = review.destinationBaseRes,
            path = review.destinationPath,
        )
        DirectionAndRiskSection(review)
        if (review.hasFollowup) {
            RoundSyncBanner(
                text = stringResource(R.string.first_transfer_followup_warning),
                tone = RoundSyncBannerTone.Warning,
                iconRes = R.drawable.ic_twotone_info_24,
            )
        }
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

@Suppress("LongParameterList")
@Composable
private fun TransferEndpoint(
    label: String,
    remoteId: String?,
    baseRes: Int?,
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
            if (baseRes != null) {
                Text(
                    text = stringResource(baseRes),
                    style = MaterialTheme.typography.labelSmall,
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
