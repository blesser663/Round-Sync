package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Fragments.PermissionUiState
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun PermissionScreenContent(
    state: PermissionUiState,
    onRequestStorage: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestBatteryOptimizations: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (state.loading) {
            RoundSyncLoadingState(label = stringResource(R.string.wave8_permissions_loading))
        } else {
            PermissionContent(
                state = state,
                onRequestStorage = onRequestStorage,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onRequestBatteryOptimizations = onRequestBatteryOptimizations,
            )
        }
    }
}

@Composable
private fun PermissionContent(
    state: PermissionUiState,
    onRequestStorage: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestBatteryOptimizations: () -> Unit,
) {
    val rows = remember(state) { permissionRows(state) }
    val summary = remember(state) { permissionSummary(state) }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = FormContentMaxWidth)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = RoundSyncSpacing.PageHorizontal,
                        top = RoundSyncSpacing.PageVertical,
                        end = RoundSyncSpacing.PageHorizontal,
                        bottom = RoundSyncSpacing.Large,
                    ),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.CardVertical),
        ) {
            PermissionSummaryHeader(summary = summary)
            rows.forEach { row ->
                PermissionCard(
                    row = row,
                    onAction =
                        when (row.type) {
                            PermissionType.NOTIFICATIONS -> onOpenNotificationSettings
                            PermissionType.BATTERY_OPTIMIZATION -> onRequestBatteryOptimizations
                            PermissionType.STORAGE -> onRequestStorage
                        },
                )
            }
        }
    }
}

@Composable
private fun PermissionSummaryHeader(summary: PermissionSummaryUi) {
    val tokens = RoundSyncTokens.colors
    val containerColor = if (summary.allGranted) tokens.softAccent else tokens.warningBackground
    val contentColor = if (summary.allGranted) tokens.onSoftAccent else tokens.warning
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    heading()
                },
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoundSyncSpacing.CardHorizontal,
                        vertical = 10.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(summary.iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(summary.titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                )
                Text(
                    text = stringResource(summary.messageRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
        }
    }
}

@Composable
private fun PermissionCard(
    row: PermissionRowUi,
    onAction: () -> Unit,
) {
    RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
        PermissionCardHeader(row = row, onAction = onAction)
        HorizontalDivider(
            thickness = 1.dp,
            color = RoundSyncTokens.colors.border.copy(alpha = 0.5f),
        )
        Text(
            text = stringResource(row.descriptionRes),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoundSyncSpacing.CardHorizontal,
                        vertical = 12.dp,
                    ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun PermissionCardHeader(
    row: PermissionRowUi,
    onAction: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                .padding(start = RoundSyncSpacing.CardHorizontal, top = 10.dp, end = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionHeading(row = row, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(RoundSyncSpacing.ExtraSmall))
        if (row.granted) {
            Box(
                modifier = Modifier.size(RoundSyncSpacing.MinTouchTarget),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_twotone_check_circle_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
        } else {
            PermissionActionButton(row = row, onAction = onAction)
        }
    }
}

@Composable
private fun PermissionHeading(
    row: PermissionRowUi,
    modifier: Modifier = Modifier,
) {
    val tokens = RoundSyncTokens.colors
    val statusText =
        stringResource(
            if (row.granted) {
                R.string.wave8_permissions_status_granted
            } else {
                R.string.wave8_permissions_status_needs_attention
            },
        )
    val statusColor = if (row.granted) tokens.secondaryText else tokens.warning
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionIconTile(type = row.type, granted = row.granted)
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(row.titleRes),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
            )
        }
    }
}

@Composable
private fun PermissionActionButton(
    row: PermissionRowUi,
    onAction: () -> Unit,
) {
    RoundSyncButton(
        text = stringResource(row.actionLabelRes),
        onClick = onAction,
        style = RoundSyncButtonStyle.Tonal,
    )
}

@Composable
private fun PermissionIconTile(
    type: PermissionType,
    granted: Boolean,
) {
    val tokens = RoundSyncTokens.colors
    val containerColor = if (granted) tokens.softAccent else tokens.warningBackground
    val contentColor = if (granted) tokens.onSoftAccent else tokens.warning
    Box(
        modifier =
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        when (type) {
            PermissionType.NOTIFICATIONS -> {
                Icon(
                    painter = painterResource(R.drawable.ic_notifications),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                )
            }

            PermissionType.BATTERY_OPTIMIZATION -> {
                PermissionBatteryGlyph(
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                )
            }

            PermissionType.STORAGE -> {
                Icon(
                    painter = painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun PermissionBatteryGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.8.dp.toPx()
        val inset = strokeWidth / 2f
        val cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        val bodyWidth = size.width * 0.78f
        val bodyHeight = size.height * 0.52f
        val bodyTop = (size.height - bodyHeight) / 2f
        drawRoundRect(
            color = tint,
            topLeft = Offset(inset, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = cornerRadius,
            style =
                Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
        val nubLeft = inset + bodyWidth + 1.5.dp.toPx()
        val nubWidth = (size.width - inset - nubLeft).coerceAtLeast(1.dp.toPx())
        val nubHeight = bodyHeight * 0.42f
        val nubTop = (size.height - nubHeight) / 2f
        drawRoundRect(
            color = tint,
            topLeft = Offset(nubLeft, nubTop),
            size = Size(nubWidth, nubHeight),
            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
        )
    }
}
