package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R

private val MoveBarShape = RoundedCornerShape(24.dp)
private const val COMPACT_MOVE_WIDTH_DP = 320f
private const val COMPACT_MOVE_FONT_SCALE = 1.25f

@Composable
internal fun ExplorerMoveBar(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val moveCount = state.moveItems.size
    val summary =
        if (moveCount > 0) {
            pluralStringResource(R.plurals.explorer_move_count, moveCount, moveCount)
        } else {
            stringResource(R.string.move)
        }
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(explorerResourceTag(R.id.move_bar))
                .semantics(mergeDescendants = true) {},
        shape = MoveBarShape,
        color = palette.surface,
        contentColor = palette.text,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.35f)),
        shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compact =
                maxWidth < COMPACT_MOVE_WIDTH_DP.dp ||
                    LocalDensity.current.fontScale > COMPACT_MOVE_FONT_SCALE
            if (compact) {
                ExplorerMoveBarCompact(
                    summary = summary,
                    confirmEnabled = state.moveConfirmEnabled,
                    onEvent = onEvent,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                ExplorerMoveBarWide(
                    summary = summary,
                    confirmEnabled = state.moveConfirmEnabled,
                    onEvent = onEvent,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ExplorerMoveBarCompact(
    summary: String,
    confirmEnabled: Boolean,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExplorerMoveNewFolderButton(onEvent)
            Spacer(Modifier.width(4.dp))
            ExplorerMoveSummary(
                summary = summary,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
        }
        Spacer(Modifier.size(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExplorerMoveCancelButton(onEvent, Modifier.weight(1f))
            ExplorerMoveConfirmButton(confirmEnabled, onEvent, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ExplorerMoveBarWide(
    summary: String,
    confirmEnabled: Boolean,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExplorerMoveNewFolderButton(onEvent)
        Spacer(Modifier.width(4.dp))
        ExplorerMoveSummary(summary = summary, modifier = Modifier.weight(1f), maxLines = 2)
        Spacer(Modifier.width(8.dp))
        ExplorerMoveCancelButton(onEvent)
        Spacer(Modifier.width(8.dp))
        ExplorerMoveConfirmButton(confirmEnabled, onEvent)
    }
}

@Composable
private fun ExplorerMoveNewFolderButton(onEvent: (ExplorerEvent) -> Unit) {
    val palette = LocalExplorerPalette.current
    IconButton(
        onClick = { onEvent(ExplorerEvent.NewFolderDialogRequested) },
        modifier =
            Modifier
                .size(48.dp)
                .testTag(explorerResourceTag(R.id.new_folder)),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_create_new_folder),
            contentDescription = stringResource(R.string.new_folder),
            tint = palette.accent,
        )
    }
}

@Composable
private fun ExplorerMoveSummary(
    summary: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
) {
    val palette = LocalExplorerPalette.current
    Text(
        text = summary,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = palette.text,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(end = 4.dp),
    )
}

@Composable
private fun ExplorerMoveCancelButton(
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    OutlinedButton(
        onClick = { onEvent(ExplorerEvent.CancelMove) },
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .testTag(explorerResourceTag(R.id.cancel_move)),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors =
            ButtonDefaults.outlinedButtonColors(
                contentColor = palette.accent,
                containerColor = Color.Transparent,
            ),
    ) {
        Text(
            text = stringResource(R.string.cancel),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExplorerMoveConfirmButton(
    confirmEnabled: Boolean,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    Button(
        onClick = { onEvent(ExplorerEvent.ConfirmMove) },
        enabled = confirmEnabled,
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .testTag(explorerResourceTag(R.id.select_move)),
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
                disabledContainerColor = palette.disabled,
                disabledContentColor = palette.off,
            ),
    ) {
        Text(
            text = stringResource(R.string.select),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
