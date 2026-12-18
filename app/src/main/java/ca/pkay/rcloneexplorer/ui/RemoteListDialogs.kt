package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteDeleteError
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel

@Composable
internal fun RemoteListDialogHost(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    when (val dialog = state.dialog) {
        null -> {
            Unit
        }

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
            DeleteRemoteDialog(
                remote = dialog.remote,
                deleting = state.deleting,
                errorMessage = state.deleteError.messageFor(dialog.remote.name),
                onEvent = onEvent,
            )
        }
    }
}

@Composable
private fun DeleteRemoteDialog(
    remote: RemoteListItem,
    deleting: Boolean,
    errorMessage: String?,
    onEvent: (RemoteListEvent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = {
            if (!deleting) {
                onEvent(RemoteListEvent.DismissDialog)
            }
        },
        title = {
            Text(
                text = stringResource(R.string.delete_remote_title),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            DeleteRemoteDialogText(remote = remote, errorMessage = errorMessage)
        },
        confirmButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.DeleteConfirmed(remote)) },
                enabled = !deleting,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.delete),
                    color =
                        if (deleting) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                enabled = !deleting,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun DeleteRemoteDialogText(
    remote: RemoteListItem,
    errorMessage: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = remote.displayName,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (errorMessage != null) {
            Text(
                text = errorMessage,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun RemoteDeleteError?.messageFor(remoteName: String): String? =
    this
        ?.takeIf { it.remoteName == remoteName }
        ?.let { error ->
            when (error) {
                is RemoteDeleteError.Failed -> {
                    error.message
                }

                is RemoteDeleteError.ReferencedByTasks -> {
                    val label = if (error.taskIds.size == 1) "task" else "tasks"
                    "Cannot delete: used by $label ${error.taskIds.joinToString()}"
                }
            }
        }

@Composable
private fun RenameRemoteDialog(
    remote: RemoteListItem,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var displayName by remember(remote.name) { mutableStateOf(remote.displayName) }
    AlertDialog(
        onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
        title = {
            Text(
                text = stringResource(R.string.rename_remote),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text(stringResource(R.string.remote_properties_remote_name)) },
                trailingIcon =
                    if (displayName.isNotEmpty()) {
                        {
                            ClearTextFieldButton(onClear = { displayName = "" })
                        }
                    } else {
                        null
                    },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.RenameConfirmed(remote, displayName)) },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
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
        title = {
            Text(
                text = stringResource(R.string.select_remotes_to_hide),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            HiddenRemotesList(
                remotes = state.allRemotes,
                selected = selected,
                onSelectionChange = { selected = it },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.SetHiddenRemotes(selected)) },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
    )
}

@Composable
private fun HiddenRemotesList(
    remotes: List<RemoteListItem>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
    ) {
        remotes.forEach { remote ->
            val checked = remote.name in selected
            HiddenRemoteRow(
                displayName = remote.displayName,
                checked = checked,
                onToggle = {
                    val nextSelection =
                        if (checked) {
                            selected - remote.name
                        } else {
                            selected + remote.name
                        }
                    onSelectionChange(nextSelection)
                },
            )
        }
    }
}

@Composable
private fun HiddenRemoteRow(
    displayName: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ).semantics(mergeDescendants = true) {}
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = displayName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
