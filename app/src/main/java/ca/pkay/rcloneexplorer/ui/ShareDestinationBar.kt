package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun ShareDestinationBar(
    onNewFolder: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .topDivider(RoundSyncTokens.colors.border),
            contentAlignment = Alignment.Center,
        ) {
            ShareDestinationBarRow(
                onNewFolder = onNewFolder,
                onCancel = onCancel,
                onSelect = onSelect,
            )
        }
    }
}

private fun Modifier.topDivider(color: androidx.compose.ui.graphics.Color): Modifier =
    drawBehind {
        val stroke = 1.dp.toPx()
        drawLine(
            color = color,
            start = Offset(0f, stroke / 2f),
            end = Offset(size.width, stroke / 2f),
            strokeWidth = stroke,
        )
    }

@Composable
private fun ShareDestinationBarRow(
    onNewFolder: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onNewFolder,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_create_new_folder),
                contentDescription = stringResource(R.string.new_folder),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = onCancel,
            colors =
                ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.cancel),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(Modifier.width(RoundSyncSpacing.Small))
        RoundSyncButton(
            text = stringResource(R.string.select),
            onClick = onSelect,
            modifier = Modifier.defaultMinSize(minWidth = 88.dp),
        )
    }
}
