package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
                    painter = painterResource(R.drawable.ic_wave11_check_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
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
    val statusText =
        stringResource(
            if (row.granted) {
                R.string.wave8_permissions_status_granted
            } else {
                R.string.wave8_permissions_status_needs_attention
            },
        )
    Row(
        modifier =
            modifier.semantics(mergeDescendants = true) {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionIcon(type = row.type)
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
                color = RoundSyncTokens.colors.secondaryText,
            )
        }
    }
}

@Composable
private fun PermissionActionButton(
    row: PermissionRowUi,
    onAction: () -> Unit,
) {
    TextButton(
        onClick = onAction,
        modifier =
            Modifier.defaultMinSize(
                minWidth = RoundSyncSpacing.MinTouchTarget,
                minHeight = RoundSyncSpacing.MinTouchTarget,
            ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
    ) {
        Text(
            text = stringResource(row.actionLabelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun PermissionIcon(type: PermissionType) {
    val tint = MaterialTheme.colorScheme.onSurface
    when (type) {
        PermissionType.NOTIFICATIONS -> {
            Icon(
                painter = painterResource(R.drawable.ic_wave11_notifications),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }

        PermissionType.BATTERY_OPTIMIZATION -> {
            PermissionBatteryGlyph(
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }

        PermissionType.STORAGE -> {
            Icon(
                painter = painterResource(R.drawable.ic_wave11_folder),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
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
