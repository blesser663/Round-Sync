package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListAbiState
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.getRemoteIcon
import ca.pkay.rcloneexplorer.RemoteConfig.remoteListAbiState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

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
            RoundSyncLoadingState(label = stringResource(R.string.remote_list_loading))
        }

        state.loadError -> {
            RemoteListLoadError(onRetry = { onEvent(RemoteListEvent.RetryLoad) })
        }

        !state.compatible -> {
            ConfigMessage(
                messageRes =
                    when (remoteListAbiState(state.abis.toTypedArray())) {
                        RemoteListAbiState.ARM_DOWNGRADE -> R.string.abi_not_supported_arm_downgrade
                        else -> R.string.abi_not_supported
                    },
            )
        }

        !state.configFileCreated || state.allRemotes.isEmpty() -> {
            EmptyConfiguration(
                onAddRemote = { onEvent(RemoteListEvent.AddRemote) },
                onImportConfiguration = { onEvent(RemoteListEvent.ImportConfiguration) },
            )
        }

        state.remotes.isEmpty() -> {
            HiddenRemotesState(onEvent = onEvent)
        }

        else -> {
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
                        androidx.compose.foundation.layout
                            .PaddingValues(top = 4.dp, bottom = 88.dp),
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
            AddRemoteFab(onEvent = onEvent)
        }
    }
}

@Composable
private fun HiddenRemotesState(onEvent: (RemoteListEvent) -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.remote_list_all_hidden),
            modifier =
                Modifier
                    .semantics { heading() }
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(RoundSyncSpacing.Large),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
    AddRemoteFab(onEvent = onEvent)
}

@Composable
private fun AddRemoteFab(onEvent: (RemoteListEvent) -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
        FloatingActionButton(
            onClick = { onEvent(RemoteListEvent.AddRemote) },
            modifier = Modifier.padding(16.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = stringResource(R.string.add_remote),
            )
        }
    }
}

@Composable
private fun ConfigMessage(messageRes: Int) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(RoundSyncSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_empty_box),
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.ooops),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(messageRes),
                modifier = Modifier.widthIn(max = 360.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun EmptyConfiguration(
    onAddRemote: () -> Unit,
    onImportConfiguration: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(RoundSyncSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_empty_box),
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.ooops),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.no_config_found),
                modifier = Modifier.widthIn(max = 360.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onImportConfiguration,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(text = stringResource(R.string.import_configuration))
            }
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
            FloatingActionButton(
                onClick = onAddRemote,
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.add_remote),
                )
            }
        }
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
                .padding(8.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = openLabel,
                ) { onEvent(RemoteListEvent.Open(remote)) },
        shape = MaterialTheme.shapes.large,
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(remote.getRemoteIcon()),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(16.dp))
            if (remote.isPinned) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = stringResource(R.string.remote_pinned_content_description),
                    modifier =
                        Modifier
                            .size(20.dp)
                            .rotate(40f),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = remote.displayName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
private fun RemoteOptionsMenu(
    remote: RemoteListItem,
    supportsHomeScreenShortcuts: Boolean,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    fun dismissAnd(block: () -> Unit) {
        expanded = false
        block()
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
            RemoteMenuItem(
                labelRes = if (remote.isPinned) R.string.unpin_from_the_top else R.string.pin_to_the_top,
                onClick = { dismissAnd { onEvent(RemoteListEvent.TogglePin(remote)) } },
            )
            RemoteMenuItem(
                labelRes =
                    if (remote.isDrawerPinned) {
                        R.string.unpin_from_drawer
                    } else {
                        R.string.pin_to_drawer
                    },
                onClick = { dismissAnd { onEvent(RemoteListEvent.ToggleDrawerPin(remote)) } },
            )
            RemoteMenuItem(
                labelRes = R.string.rename,
                onClick = { dismissAnd { onEvent(RemoteListEvent.ShowRenameDialog(remote)) } },
            )
            RemoteMenuItem(
                labelRes = R.string.edit,
                onClick = { dismissAnd { onEvent(RemoteListEvent.Edit(remote)) } },
            )
            RemoteMenuItem(
                labelRes = R.string.delete,
                onClick = { dismissAnd { onEvent(RemoteListEvent.ShowDeleteDialog(remote)) } },
            )
            RemoteMenuItem(
                labelRes = R.string.properties,
                onClick = { dismissAnd { onEvent(RemoteListEvent.Properties(remote)) } },
            )
            if (supportsHomeScreenShortcuts) {
                RemoteMenuItem(
                    labelRes = R.string.add_to_home_screen,
                    onClick = { dismissAnd { onEvent(RemoteListEvent.AddToHomeScreen(remote)) } },
                )
            }
        }
    }
}

@Composable
private fun RemoteMenuItem(
    labelRes: Int,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        onClick = onClick,
    )
}
