package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField

@Composable
internal fun FilePickerDialogHost(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    dialogs: FilePickerDialogState,
    onDismiss: (FilePickerDialogState.Kind) -> Unit,
) {
    if (dialogs.showStorage) {
        StorageDialog(
            state = state,
            onDismiss = { onDismiss(FilePickerDialogState.Kind.STORAGE) },
            onSelect = { path ->
                onDismiss(FilePickerDialogState.Kind.STORAGE)
                onEvent(FilePickerEvent.SwitchStorage(path))
            },
        )
    }
    if (dialogs.showSort) {
        SortSelectionDialog(
            sortOrder = state.sortOrder,
            onDismiss = { onDismiss(FilePickerDialogState.Kind.SORT) },
            onSelect = { field, ascending ->
                onDismiss(FilePickerDialogState.Kind.SORT)
                onEvent(FilePickerEvent.SortSelected(field, ascending))
            },
        )
    }
    if (dialogs.showNewFolder) {
        NewFolderDialog(
            onDismiss = { onDismiss(FilePickerDialogState.Kind.NEW_FOLDER) },
            onConfirm = { name ->
                onDismiss(FilePickerDialogState.Kind.NEW_FOLDER)
                onEvent(FilePickerEvent.CreateFolder(name))
            },
        )
    }
}

@Composable
internal fun StorageDialog(
    state: FilePickerState,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var selectedPath by rememberSaveable(state.rootPath) { mutableStateOf(state.rootPath) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.select_storage)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
            ) {
                state.storageRoots.forEach { root ->
                    val isSelected = root == selectedPath
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .selectable(
                                    selected = isSelected,
                                    onClick = { selectedPath = root },
                                    role = Role.RadioButton,
                                ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(root)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(selectedPath) }) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun SortSelectionDialog(
    sortOrder: Int,
    onDismiss: () -> Unit,
    onSelect: (SortField, Boolean) -> Unit,
) {
    var field by rememberSaveable(sortOrder) { mutableStateOf(FilePickerLogic.sortFieldFor(sortOrder)) }
    var ascending by rememberSaveable(sortOrder) { mutableStateOf(FilePickerLogic.isAscending(sortOrder)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sort)) },
        text = {
            Column {
                Column(modifier = Modifier.selectableGroup()) {
                    SortOptionRow(
                        labelRes = R.string.sort_by_name,
                        selected = field == SortField.NAME,
                        onSelect = { field = SortField.NAME },
                    )
                    SortOptionRow(
                        labelRes = R.string.sort_by_date_modified,
                        selected = field == SortField.DATE,
                        onSelect = { field = SortField.DATE },
                    )
                    SortOptionRow(
                        labelRes = R.string.sort_by_size,
                        selected = field == SortField.SIZE,
                        onSelect = { field = SortField.SIZE },
                    )
                }
                Spacer(Modifier.height(16.dp))
                Column(modifier = Modifier.selectableGroup()) {
                    SortOptionRow(
                        labelRes = R.string.sort_ascending,
                        selected = ascending,
                        onSelect = { ascending = true },
                    )
                    SortOptionRow(
                        labelRes = R.string.sort_descending,
                        selected = !ascending,
                        onSelect = { ascending = false },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(field, ascending) }) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun SortOptionRow(
    labelRes: Int,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(labelRes))
    }
}

@Composable
internal fun NewFolderDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var folderName by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_new_folder)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.type_new_folder_name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(stringResource(R.string.hint_new_folder)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(folderName) }) {
                Text(stringResource(R.string.okay_confirmation))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
