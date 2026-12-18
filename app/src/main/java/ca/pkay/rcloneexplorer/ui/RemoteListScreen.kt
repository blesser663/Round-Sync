package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListAbiState
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.getRemoteIcon
import ca.pkay.rcloneexplorer.RemoteConfig.remoteListAbiState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun RemoteListScreen(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            RemoteListContent(state = state, onEvent = onEvent)
            RemoteListDialogHost(state = state, onEvent = onEvent)
        }
    }
}

@Composable
private fun RemoteListContent(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    when {
        state.loading -> {
            RoundSyncLoadingState(
                label = stringResource(R.string.remote_list_loading),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        state.loadError -> {
            RemoteListLoadError(onRetry = { onEvent(RemoteListEvent.RetryLoad) })
        }

        !state.compatible -> {
            CenteredListMessage(
                titleRes = R.string.ooops,
                descriptionRes =
                    when (remoteListAbiState(state.abis.toTypedArray())) {
                        RemoteListAbiState.ARM_DOWNGRADE -> R.string.abi_not_supported_arm_downgrade
                        else -> R.string.abi_not_supported
                    },
                onEvent = null,
            )
        }

        !state.configFileCreated || state.allRemotes.isEmpty() -> {
            EmptyConfiguration(
                onAddRemote = { onEvent(RemoteListEvent.AddRemote) },
                onImportConfiguration = { onEvent(RemoteListEvent.ImportConfiguration) },
            )
        }

        state.remotes.isEmpty() -> {
            CenteredListMessage(
                titleRes = R.string.remote_list_all_hidden,
                descriptionRes = null,
                onEvent = onEvent,
            )
        }

        else -> {
            RemoteListRows(state = state, onEvent = onEvent)
            AddRemoteFab(onEvent = onEvent)
        }
    }
}

@Composable
private fun RemoteListRows(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .widthIn(max = ListContentMaxWidth)
                    .fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 4.dp,
                    bottom = 88.dp,
                ),
        ) {
            items(state.remotes, key = { it.name }) { remote ->
                RemoteCard(
                    remote = remote,
                    supportsHomeScreenShortcuts = state.supportsHomeScreenShortcuts,
                    onEvent = onEvent,
                )
            }
        }
    }
}

@Composable
private fun CenteredListMessage(
    titleRes: Int,
    descriptionRes: Int?,
    onEvent: ((RemoteListEvent) -> Unit)?,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(titleRes),
            description = descriptionRes?.let { stringResource(it) },
            iconRes = R.drawable.ic_empty_box,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
        )
    }
    if (onEvent != null) {
        AddRemoteFab(onEvent = onEvent)
    }
}

@Composable
private fun AddRemoteFab(onEvent: (RemoteListEvent) -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
        RoundSyncFab(
            onClick = { onEvent(RemoteListEvent.AddRemote) },
            contentDescription = stringResource(R.string.add_remote),
            iconRes = R.drawable.ic_add,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun EmptyConfiguration(
    onAddRemote: () -> Unit,
    onImportConfiguration: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        RoundSyncEmptyState(
            title = stringResource(R.string.ooops),
            description = stringResource(R.string.no_config_found),
            iconRes = R.drawable.ic_empty_box,
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            action = {
                RoundSyncButton(
                    text = stringResource(R.string.import_configuration),
                    onClick = onImportConfiguration,
                    style = RoundSyncButtonStyle.Primary,
                )
            },
        )
        AddRemoteFab(onEvent = { _ -> onAddRemote() })
    }
}

@Composable
private fun RemoteCard(
    remote: RemoteListItem,
    supportsHomeScreenShortcuts: Boolean,
    onEvent: (RemoteListEvent) -> Unit,
) {
    val openLabel = stringResource(R.string.agent2_open_remote)
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.CardVertical / 2)
                .clickable(
                    role = Role.Button,
                    onClickLabel = openLabel,
                ) { onEvent(RemoteListEvent.Open(remote)) },
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, RoundSyncTokens.colors.border),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                    .padding(
                        start = RoundSyncSpacing.CardHorizontal,
                        top = 8.dp,
                        bottom = 8.dp,
                        end = 4.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteLeadingIcon(remote = remote)
            RemoteRowText(
                remote = remote,
                modifier = Modifier.weight(1f),
            )
            RemoteOptionsMenu(
                remote = remote,
                supportsHomeScreenShortcuts = supportsHomeScreenShortcuts,
                onEvent = onEvent,
            )
        }
    }
}

@Composable
private fun RemoteLeadingIcon(remote: RemoteListItem) {
    Box(
        modifier =
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(RoundSyncTokens.colors.softAccent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(remote.getRemoteIcon()),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(24.dp),
        )
    }
    Spacer(Modifier.width(RoundSyncSpacing.Medium))
}

@Composable
private fun RemoteRowText(
    remote: RemoteListItem,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = remote.displayName,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (remote.isPinned) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = stringResource(R.string.remote_pinned_content_description),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier =
                        Modifier
                            .size(16.dp)
                            .rotate(40f),
                )
            }
        }
        val drawerPinnedLabel =
            if (remote.isDrawerPinned) {
                stringResource(R.string.wave8_remote_drawer_pinned)
            } else {
                null
            }
        val metadata =
            listOfNotNull(
                remote.typeReadable.takeIf { it.isNotBlank() },
                drawerPinnedLabel,
            )
        if (metadata.isNotEmpty()) {
            Text(
                text = metadata.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = RoundSyncTokens.colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RemoteOptionsMenu(
    remote: RemoteListItem,
    supportsHomeScreenShortcuts: Boolean,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val dismissAnd: (RemoteListEvent) -> Unit = { event ->
        expanded = false
        onEvent(event)
    }
    val actions: List<Pair<Int, RemoteListEvent>> =
        buildList {
            add(
                (if (remote.isPinned) R.string.unpin_from_the_top else R.string.pin_to_the_top) to
                    RemoteListEvent.TogglePin(remote),
            )
            add(
                (if (remote.isDrawerPinned) R.string.unpin_from_drawer else R.string.pin_to_drawer) to
                    RemoteListEvent.ToggleDrawerPin(remote),
            )
            add(R.string.rename to RemoteListEvent.ShowRenameDialog(remote))
            add(R.string.edit to RemoteListEvent.Edit(remote))
            add(R.string.delete to RemoteListEvent.ShowDeleteDialog(remote))
            add(R.string.properties to RemoteListEvent.Properties(remote))
            if (supportsHomeScreenShortcuts) {
                add(R.string.add_to_home_screen to RemoteListEvent.AddToHomeScreen(remote))
            }
        }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.remote_options_content_description),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            actions.forEach { (labelRes, event) ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    onClick = { dismissAnd(event) },
                )
            }
        }
    }
}
