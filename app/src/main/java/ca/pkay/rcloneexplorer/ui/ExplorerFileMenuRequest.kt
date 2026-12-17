package ca.pkay.rcloneexplorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R

internal data class ExplorerFileMenuRequest(
    val item: FileItem,
    val token: Long,
)

internal const val EXPLORER_FILE_MENU_PANEL_TAG = "explorer_file_menu_panel"

@Composable
@Suppress("LongMethod")
internal fun ExplorerFileMenuOverlay(
    request: ExplorerFileMenuRequest,
    onEvent: (ExplorerEvent) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val scrimInteraction = remember { MutableInteractionSource() }
    val dismissLabel = stringResource(R.string.cancel)
    val scrollState = remember(request.token) { ScrollState(0) }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f)),
    ) {
        // Keep the dismiss target as a sibling of the menu so its clickable semantics
        // never merge the sheet's title and action labels into one accessibility node.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClickLabel = dismissLabel,
                        onClick = onDismiss,
                    ),
        )
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val horizontalMargin = if (maxWidth < 360.dp) 8.dp else 12.dp
            Surface(
                modifier =
                    Modifier
                        .padding(horizontal = horizontalMargin, vertical = 16.dp)
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .testTag(EXPLORER_FILE_MENU_PANEL_TAG),
                shape = RoundedCornerShape(24.dp),
                color = palette.surface,
                contentColor = palette.text,
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.45f)),
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(scrollState),
                ) {
                    Text(
                        text = request.item.name,
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp)
                                .semantics { heading() },
                    )
                    explorerFileMenuOptions(request.item, request.item.remote).forEachIndexed { index, option ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = palette.border.copy(alpha = 0.18f),
                            )
                        }
                        ExplorerFileMenuItem(
                            option = option,
                            isDanger = option.id == R.id.action_delete,
                            onClick = {
                                onDismiss()
                                onEvent(option.event)
                            },
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                }
            }
        }
    }
}

@Composable
private fun ExplorerFileMenuItem(
    option: ExplorerFileMenuOption,
    isDanger: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalExplorerPalette.current
    val tint = if (isDanger) palette.danger else palette.accent
    val background = if (isDanger) palette.dangerContainer else Color.Transparent
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .testTag(explorerResourceTag(option.id))
                .background(background, RoundedCornerShape(14.dp))
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) { role = Role.Button }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .background(
                        if (isDanger) Color.Transparent else palette.soft,
                        RoundedCornerShape(12.dp),
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(explorerFileMenuIcon(option.id)),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(option.labelRes),
            color = if (isDanger) palette.danger else palette.text,
            fontWeight = if (isDanger) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

@DrawableRes
private fun explorerFileMenuIcon(id: Int): Int =
    when (id) {
        R.id.action_file_properties -> R.drawable.ic_info_outline
        R.id.action_open_as -> R.drawable.ic_folder_open
        R.id.action_download -> R.drawable.ic_file_download
        R.id.action_move -> R.drawable.ic_folder_move
        R.id.action_rename -> R.drawable.ic_edit
        R.id.action_delete -> R.drawable.ic_delete
        R.id.action_link -> R.drawable.ic_cloud
        R.id.action_serve -> R.drawable.ic_streaming
        R.id.action_sync -> R.drawable.ic_twotone_rounded_cloud_sync_24
        else -> R.drawable.ic_file
    }
