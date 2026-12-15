package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListAbiState
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.RemoteConfig.remoteListAbiState

internal sealed interface RemoteListEvent {
    data class Open(val remote: RemoteItem) : RemoteListEvent

    data object AddRemote : RemoteListEvent

    data object ImportConfiguration : RemoteListEvent

    data class Edit(val remote: RemoteItem) : RemoteListEvent

    data class Properties(val remote: RemoteItem) : RemoteListEvent

    data class TogglePin(val remote: RemoteItem) : RemoteListEvent

    data class ToggleDrawerPin(val remote: RemoteItem) : RemoteListEvent

    data class AddToHomeScreen(val remote: RemoteItem) : RemoteListEvent

    data class ShowRenameDialog(val remote: RemoteItem) : RemoteListEvent

    data class ShowDeleteDialog(val remote: RemoteItem) : RemoteListEvent

    data class RenameConfirmed(val remote: RemoteItem, val displayName: String) : RemoteListEvent

    data class DeleteConfirmed(val remote: RemoteItem) : RemoteListEvent

    data class SetHiddenRemotes(val names: Set<String>) : RemoteListEvent

    data object DismissDialog : RemoteListEvent
}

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
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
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
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.remote_list_all_hidden),
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            AddRemoteFab(onEvent = onEvent)
        }

        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 88.dp),
            ) {
                items(state.remotes, key = { it.name }) { remote ->
                    RemoteCard(
                        remote = remote,
                        supportsHomeScreenShortcuts = state.supportsHomeScreenShortcuts,
                        onEvent = onEvent,
                    )
                }
            }
            AddRemoteFab(onEvent = onEvent)
        }
    }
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
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_empty_box),
                contentDescription = stringResource(R.string.empty_state_icon),
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.ooops),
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
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_empty_box),
                contentDescription = stringResource(R.string.empty_state_icon),
                modifier = Modifier.size(96.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.ooops),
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
    remote: RemoteItem,
    supportsHomeScreenShortcuts: Boolean,
    onEvent: (RemoteListEvent) -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .clickable { onEvent(RemoteListEvent.Open(remote)) },
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(remote.getRemoteIcon()),
                contentDescription = stringResource(R.string.remote_icon),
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
    remote: RemoteItem,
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

@Composable
private fun RemoteListDialogHost(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    when (val dialog = state.dialog) {
        null -> Unit
        RemoteListDialog.HiddenRemotes -> {
            HiddenRemotesDialog(
                state = state,
                onEvent = onEvent,
            )
        }

        is RemoteListDialog.Rename -> {
            RenameRemoteDialog(
                remote = dialog.remote,
                onEvent = onEvent,
            )
        }

        is RemoteListDialog.Delete -> {
            AlertDialog(
                onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
                title = { Text(stringResource(R.string.delete_remote_title)) },
                text = { Text(dialog.remote.displayName) },
                confirmButton = {
                    TextButton(onClick = { onEvent(RemoteListEvent.DeleteConfirmed(dialog.remote)) }) {
                        Text(stringResource(R.string.delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onEvent(RemoteListEvent.DismissDialog) }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun RenameRemoteDialog(
    remote: RemoteItem,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var displayName by remember(remote.name) { mutableStateOf(remote.displayName) }
    AlertDialog(
        onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
        title = { Text(stringResource(R.string.rename_remote)) },
        text = {
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text(stringResource(R.string.remote_properties_remote_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onEvent(RemoteListEvent.RenameConfirmed(remote, displayName)) }) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(RemoteListEvent.DismissDialog) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun HiddenRemotesDialog(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var selected by remember(state.hiddenRemoteNames) { mutableStateOf(state.hiddenRemoteNames) }
    AlertDialog(
        onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
        title = { Text(stringResource(R.string.select_remotes_to_hide)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
            ) {
                state.allRemotes.forEach { remote ->
                    val checked = remote.name in selected
                    val toggle = {
                        selected =
                            if (checked) {
                                selected - remote.name
                            } else {
                                selected + remote.name
                            }
                    }
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { toggle() }
                                .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { toggle() },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = remote.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onEvent(RemoteListEvent.SetHiddenRemotes(selected)) }) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(RemoteListEvent.DismissDialog) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
