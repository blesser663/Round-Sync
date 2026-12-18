package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
    iconRes: Int,
    errorText: String? = null,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = RoundSyncSpacing.ExtraSmall,
                ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PickerFieldSurface(
            label = label,
            value = value,
            onClick = onClick,
            iconRes = iconRes,
            errorText = errorText,
        )
        if (errorText != null) {
            PickerFieldError(errorText)
        }
    }
}

@Composable
private fun PickerFieldSurface(
    label: String,
    value: String,
    onClick: () -> Unit,
    iconRes: Int,
    errorText: String?,
) {
    Surface(
        onClick = onClick,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoundSyncSpacing.FieldMinHeight)
                .semantics {
                    if (errorText != null) {
                        error(errorText)
                    }
                },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border =
            BorderStroke(
                1.dp,
                if (errorText != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    RoundSyncTokens.colors.border
                },
            ),
        tonalElevation = 0.dp,
    ) {
        PickerFieldRow(
            label = label,
            value = value,
            iconRes = iconRes,
            errorText = errorText,
        )
    }
}

@Composable
private fun PickerFieldRow(
    label: String,
    value: String,
    iconRes: Int,
    errorText: String?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint =
                if (errorText != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        PickerFieldText(
            label = label,
            value = value,
            errorText = errorText,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            tint = RoundSyncTokens.colors.secondaryText,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PickerFieldText(
    label: String,
    value: String,
    errorText: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color =
                if (errorText != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value.ifEmpty { "\u00A0" },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PickerFieldError(errorText: String) {
    Text(
        text = errorText,
        modifier =
            Modifier
                .padding(horizontal = 4.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    error(errorText)
                },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}
