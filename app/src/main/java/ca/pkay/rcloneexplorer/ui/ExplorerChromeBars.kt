@file:Suppress("TooManyFunctions", "LongParameterList")

package ca.pkay.rcloneexplorer.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExplorerBarAction(
                id = R.id.file_download,
                iconRes = R.drawable.ic_file_download,
                labelRes = R.string.download,
                onClick = { onEvent(ExplorerEvent.DownloadSelected) },
                modifier = Modifier.weight(1f),
            )
            ExplorerBarAction(
                id = R.id.file_move,
                iconRes = R.drawable.ic_folder_move,
                labelRes = R.string.move,
                onClick = { onEvent(ExplorerEvent.MoveSelected) },
                modifier = Modifier.weight(1f),
            )
            ExplorerBarAction(
                id = R.id.file_rename,
                iconRes = R.drawable.ic_edit,
                labelRes = R.string.rename,
                enabled = state.renameEnabled,
                onClick = { onEvent(ExplorerEvent.RenameSelected) },
                modifier = Modifier.weight(1f),
            )
            ExplorerBarAction(
                id = R.id.file_delete,
                iconRes = R.drawable.ic_delete,
                labelRes = R.string.delete,
                tint = palette.danger,
                onClick = { onEvent(ExplorerEvent.DeleteSelected) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ExplorerBarAction(
    id: Int,
    @DrawableRes iconRes: Int,
    @StringRes labelRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val palette = LocalExplorerPalette.current
    val contentColor = tint ?: if (enabled) palette.accent else palette.off
    val actionModifier =
        modifier
            .testTag(explorerResourceTag(id))
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.55f)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ).semantics {
                role = Role.Button
                if (!enabled) disabled()
            }
    Column(
        modifier = actionModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = stringResource(labelRes),
            color = if (enabled) palette.text else palette.off,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
@Suppress("LongMethod")
private fun ExplorerMoveBar(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(explorerResourceTag(R.id.move_bar))
                .semantics(mergeDescendants = true) {},
        shape = BarShape,
        color = palette.surface,
        contentColor = palette.text,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = { onEvent(ExplorerEvent.CancelMove) },
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag(explorerResourceTag(R.id.cancel_move)),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        contentColor = palette.text,
                        containerColor = Color.Transparent,
                    ),
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { onEvent(ExplorerEvent.ConfirmMove) },
                enabled = state.moveConfirmEnabled,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag(explorerResourceTag(R.id.select_move)),
                shape = RoundedCornerShape(24.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
            ) {
                Text(
                    text = stringResource(R.string.select),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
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
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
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
