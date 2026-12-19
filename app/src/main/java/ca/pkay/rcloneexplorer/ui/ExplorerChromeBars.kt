package ca.pkay.rcloneexplorer.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.pkay.rcloneexplorer.R

private val BarShape = RoundedCornerShape(24.dp)
private val BarActionShape = RoundedCornerShape(16.dp)
private const val COMPACT_SELECTION_WIDTH_DP = 300f
private const val COMPACT_FONT_SCALE = 1.25f

private data class ExplorerBarActionSpec(
    val id: Int,
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val tint: Color? = null,
)

/** Selection and destination actions belong to the explorer content, independent of the shell. */
@Composable
internal fun ExplorerActionBar(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state.chromeMode) {
        ExplorerChromeMode.NORMAL -> Unit
        ExplorerChromeMode.SELECTION -> ExplorerSelectionBar(state, onEvent, modifier)
        ExplorerChromeMode.MOVE -> ExplorerMoveBar(state, onEvent, modifier)
    }
}

@Composable
private fun ExplorerSelectionBar(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(explorerResourceTag(R.id.bottom_bar))
                .semantics(mergeDescendants = true) {},
        shape = BarShape,
        color = palette.surface,
        contentColor = palette.text,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.35f)),
        shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compact =
                maxWidth < COMPACT_SELECTION_WIDTH_DP.dp ||
                    LocalDensity.current.fontScale > COMPACT_FONT_SCALE
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 6.dp),
            ) {
                ExplorerSelectionHeader(state = state, onEvent = onEvent)
                ExplorerSelectionActions(
                    state = state,
                    onEvent = onEvent,
                    compact = compact,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ExplorerSelectionHeader(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
) {
    val palette = LocalExplorerPalette.current
    val selectedCount = state.selectedItems.size
    val selectedLabel =
        pluralStringResource(
            R.plurals.explorer_selected_count,
            selectedCount,
            selectedCount,
        )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = selectedLabel,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier =
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        role = Role.Button,
                        onClick = { onEvent(ExplorerEvent.CancelSelection) },
                    ).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.explorer_clear_action),
                style = MaterialTheme.typography.labelLarge,
                color = palette.accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ExplorerSelectionActions(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val specs =
        listOf(
            ExplorerBarActionSpec(
                id = R.id.file_download,
                iconRes = R.drawable.ic_file_download,
                labelRes = R.string.download,
                onClick = { onEvent(ExplorerEvent.DownloadSelected) },
            ),
            ExplorerBarActionSpec(
                id = R.id.file_move,
                iconRes = R.drawable.ic_folder_move,
                labelRes = R.string.move,
                onClick = { onEvent(ExplorerEvent.MoveSelected) },
            ),
            ExplorerBarActionSpec(
                id = R.id.file_rename,
                iconRes = R.drawable.ic_edit,
                labelRes = R.string.rename,
                enabled = state.renameEnabled,
                onClick = { onEvent(ExplorerEvent.RenameSelected) },
            ),
            ExplorerBarActionSpec(
                id = R.id.file_delete,
                iconRes = R.drawable.ic_delete,
                labelRes = R.string.delete,
                tint = palette.danger,
                onClick = { onEvent(ExplorerEvent.DeleteSelected) },
            ),
        )
    if (compact) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth()) {
                ExplorerBarAction(specs[0], Modifier.weight(1f), horizontal = true)
                ExplorerBarAction(specs[1], Modifier.weight(1f), horizontal = true)
            }
            Row(Modifier.fillMaxWidth()) {
                ExplorerBarAction(specs[2], Modifier.weight(1f), horizontal = true)
                ExplorerBarAction(specs[3], Modifier.weight(1f), horizontal = true)
            }
        }
    } else {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            specs.forEach { spec -> ExplorerBarAction(spec, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ExplorerBarAction(
    spec: ExplorerBarActionSpec,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
) {
    val palette = LocalExplorerPalette.current
    val contentColor = spec.tint ?: if (spec.enabled) palette.accent else palette.off
    val actionModifier =
        modifier
            .testTag(explorerResourceTag(spec.id))
            .heightIn(min = if (horizontal) 48.dp else 54.dp)
            .alpha(if (spec.enabled) 1f else 0.55f)
            .clip(BarActionShape)
            .clickable(
                enabled = spec.enabled,
                role = Role.Button,
                onClick = spec.onClick,
            ).semantics {
                role = Role.Button
                if (!spec.enabled) disabled()
            }
    if (horizontal) {
        Row(
            modifier = actionModifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            ExplorerBarLabel(spec.labelRes, spec.enabled, fontSize = 13)
        }
    } else {
        Column(
            modifier = actionModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.size(3.dp))
            ExplorerBarLabel(spec.labelRes, spec.enabled, fontSize = 12)
        }
    }
}

@Composable
private fun ExplorerBarLabel(
    @StringRes labelRes: Int,
    enabled: Boolean,
    fontSize: Int,
) {
    val palette = LocalExplorerPalette.current
    Text(
        text = stringResource(labelRes),
        color = if (enabled) palette.text else palette.off,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun ExplorerFab(
    normalMode: Boolean,
    fabOpen: Boolean,
    onFabOpenChanged: (Boolean) -> Unit,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    LaunchedEffect(normalMode) {
        if (!normalMode && fabOpen) {
            onFabOpenChanged(false)
        }
    }
    if (!normalMode) return
    val actionsDescription =
        "${stringResource(R.string.fab_upload_files)}, ${stringResource(R.string.fab_new_folder)}"
    Column(
        modifier = modifier.padding(16.dp),
        horizontalAlignment = Alignment.End,
    ) {
        if (fabOpen) {
            ExplorerFabAction(
                id = R.id.fab_upload,
                iconRes = R.drawable.ic_file_upload,
                labelRes = R.string.fab_upload_files,
                onClick = {
                    onFabOpenChanged(false)
                    onEvent(ExplorerEvent.UploadRequested)
                },
            )
            Spacer(Modifier.size(10.dp))
            ExplorerFabAction(
                id = R.id.fab_add_folder,
                iconRes = R.drawable.ic_create_new_folder,
                labelRes = R.string.fab_new_folder,
                onClick = {
                    onFabOpenChanged(false)
                    onEvent(ExplorerEvent.NewFolderDialogRequested)
                },
            )
            Spacer(Modifier.size(12.dp))
        }
        FloatingActionButton(
            onClick = { onFabOpenChanged(!fabOpen) },
            modifier =
                Modifier
                    .size(56.dp)
                    .testTag(explorerResourceTag(R.id.fab_fragment_file_explorer_list))
                    .semantics { contentDescription = actionsDescription },
            shape = RoundedCornerShape(18.dp),
            containerColor = palette.accent,
            contentColor = palette.onAccent,
        ) {
            Icon(
                painter = painterResource(if (fabOpen) R.drawable.ic_close else R.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ExplorerFabAction(
    id: Int,
    @DrawableRes iconRes: Int,
    @StringRes labelRes: Int,
    onClick: () -> Unit,
) {
    val palette = LocalExplorerPalette.current
    Surface(
        modifier =
            Modifier
                .testTag(explorerResourceTag(id))
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = palette.surface,
        contentColor = palette.text,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.45f)),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(labelRes),
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
                modifier = Modifier.padding(end = 8.dp),
            )
            Box(
                modifier =
                    Modifier
                        .size(32.dp)
                        .background(palette.soft, RoundedCornerShape(16.dp))
                        .border(1.dp, palette.soft, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
