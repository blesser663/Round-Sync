package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteDeleteError
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncDialogButton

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
    RoundSyncAlertDialog(
        onDismissRequest = {
            if (!deleting) {
                onEvent(RemoteListEvent.DismissDialog)
            }
        },
        title = stringResource(R.string.delete_remote_title),
        text = {
            DeleteRemoteDialogText(remote = remote, errorMessage = errorMessage)
        },
        confirmButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.delete),
                onClick = { onEvent(RemoteListEvent.DeleteConfirmed(remote)) },
                enabled = !deleting,
                contentColor = MaterialTheme.colorScheme.error,
            )
        },
        dismissButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.cancel),
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                enabled = !deleting,
                primary = false,
            )
        },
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
            color = MaterialTheme.colorScheme.onSurface,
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
    RoundSyncAlertDialog(
        onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
        title = stringResource(R.string.rename_remote),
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
            RoundSyncDialogButton(
                text = stringResource(R.string.select),
                onClick = { onEvent(RemoteListEvent.RenameConfirmed(remote, displayName)) },
            )
        },
        dismissButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.cancel),
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                primary = false,
            )
        },
    )
}

@Composable
private fun HiddenRemotesDialog(
    state: RemoteListViewModel.UiState,
    onEvent: (RemoteListEvent) -> Unit,
) {
    var selected by remember(state.hiddenRemoteNames) { mutableStateOf(state.hiddenRemoteNames) }
    RoundSyncAlertDialog(
        onDismissRequest = { onEvent(RemoteListEvent.DismissDialog) },
        title = stringResource(R.string.select_remotes_to_hide),
        text = {
            HiddenRemotesList(
                remotes = state.allRemotes,
                selected = selected,
                onSelectionChange = { selected = it },
            )
        },
        confirmButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.select),
                onClick = { onEvent(RemoteListEvent.SetHiddenRemotes(selected)) },
            )
        },
        dismissButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.cancel),
                onClick = { onEvent(RemoteListEvent.DismissDialog) },
                primary = false,
            )
        },
    )
}

@Composable
private fun HiddenRemotesList(
    remotes: List<RemoteListItem>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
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
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
