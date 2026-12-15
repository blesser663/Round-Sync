package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar

internal data class TaskEditorCallbacks(
    val onTitleChange: (String) -> Unit,
    val onRemoteSelected: (String) -> Unit,
    val onRemotePathClick: () -> Unit,
    val onLocalPathClick: () -> Unit,
    val onDirectionSelected: (Int) -> Unit,
    val onMd5sumChange: (Boolean) -> Unit,
    val onWifiOnlyChange: (Boolean) -> Unit,
    val onDeleteExcludedChange: (Boolean) -> Unit,
    val onFilterSelected: (Long?) -> Unit,
    val onCreateFilter: () -> Unit,
    val onEditFilter: (Filter) -> Unit,
    val onDeleteFilter: (Filter) -> Unit,
    val onFailFollowupSelected: (Long) -> Unit,
    val onSuccessFollowupSelected: (Long) -> Unit,
    val onSave: () -> Unit,
)

internal fun taskDirectionDescriptionRes(direction: Int): Int =
    when (direction) {
        SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> {
            R.string.description_sync_direction_sync_toremote
        }

        SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> {
            R.string.description_sync_direction_sync_tolocal
        }

        SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> {
            R.string.description_sync_direction_copy_toremote
        }

        SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> {
            R.string.description_sync_direction_copy_tolocal
        }

        SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
        SyncDirectionObject.SYNC_BIDIRECTIONAL,
        -> {
            R.string.description_sync_direction_sync_bidirectional
        }

        else -> {
            R.string.description_sync_direction_sync_toremote
        }
    }

@Composable
internal fun TaskEditorScreen(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    onBack: () -> Unit,
) {
    val canSave = !state.loading && !state.saving && state.remotes.isNotEmpty()
    Scaffold(
        topBar = {
            RoundSyncTopAppBar(
                title = stringResource(R.string.title_activity_task),
                onBack = onBack,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { if (canSave) callbacks.onSave() },
                containerColor =
                    if (canSave) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                contentColor =
                    if (canSave) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_twotone_save_24),
                    contentDescription = stringResource(R.string.save),
                )
            }
        },
    ) { padding ->
        if (state.loading) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
            }
        } else {
            TaskEditorContent(
                state = state,
                callbacks = callbacks,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun TaskEditorContent(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val directionOptions = SyncDirectionObject.getOptionsArray(context).toList()
    val remoteNames = state.remotes.map { it.name }

    SettingsPage(modifier = modifier) {
        SettingsSection(title = stringResource(R.string.task_edit_label_name)) {
            SettingsOutlinedTextField(
                label = stringResource(R.string.task_edit_hint_title),
                value = state.title,
                onValueChange = callbacks.onTitleChange,
            )
            SettingsToggleRow(
                title = stringResource(R.string.use_md5checksum),
                summary = stringResource(R.string.task_hint_md5checksum),
                checked = state.md5sum,
                onCheckedChange = callbacks.onMd5sumChange,
            )
            SettingsToggleRow(
                title = stringResource(R.string.transfer_only_on_wifi),
                summary = stringResource(R.string.transfer_only_on_wifi_summary),
                checked = state.wifiOnly,
                onCheckedChange = callbacks.onWifiOnlyChange,
            )
            Text(
                text = stringResource(R.string.task_hint_wifi_ignore_defaults),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsSection(title = stringResource(R.string.task_edit_label_direction)) {
            SettingsDropdownRow(
                label = stringResource(R.string.task_edit_label_direction),
                options = directionOptions,
                selectedIndex = (state.direction - 1).coerceIn(0, directionOptions.lastIndex.coerceAtLeast(0)),
                onSelect = { index -> callbacks.onDirectionSelected(index + 1) },
            )
            Text(
                text = stringResource(taskDirectionDescriptionRes(state.direction)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsSection(title = stringResource(R.string.task_edit_label_local)) {
            PickerField(
                label = stringResource(R.string.task_edit_hint_local),
                value = state.localPath,
                onClick = callbacks.onLocalPathClick,
            )
        }

        SettingsSection(title = stringResource(R.string.task_edit_label_remote)) {
            if (state.remotes.isEmpty()) {
                Text(
                    text = stringResource(R.string.agent3_task_edit_no_remotes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                SettingsDropdownRow(
                    label = stringResource(R.string.task_edit_label_remote),
                    options = remoteNames,
                    selectedIndex =
                        remoteNames.indexOf(state.remoteId).coerceAtLeast(0),
                    onSelect = { index ->
                        remoteNames.getOrNull(index)?.let(callbacks.onRemoteSelected)
                    },
                )
                PickerField(
                    label = stringResource(R.string.task_edit_hint_remote),
                    value = state.remotePath,
                    onClick = callbacks.onRemotePathClick,
                )
            }
        }

        SettingsSection(title = stringResource(R.string.task_edit_label_filter)) {
            FilterSelector(state = state, callbacks = callbacks)
            Text(
                text = stringResource(R.string.task_edit_description_filter),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsToggleRow(
                title = stringResource(R.string.task_edit_exclude_delete_toggle_text),
                summary = null,
                checked = state.deleteExcluded,
                onCheckedChange = callbacks.onDeleteExcludedChange,
            )
        }

        val followupIds = listOf(-1L) + state.tasks.map { it.id }
        val followupLabels =
            listOf(stringResource(R.string.agent3_task_edit_followup_none)) +
                state.tasks.map { it.title }
        SettingsSection(title = stringResource(R.string.agent3_task_edit_label_on_failure)) {
            SettingsDropdownRow(
                label = stringResource(R.string.agent3_task_edit_label_on_failure),
                options = followupLabels,
                selectedIndex =
                    followupIds.indexOf(state.onFailFollowup).coerceAtLeast(0),
                onSelect = { index ->
                    followupIds.getOrNull(index)?.let(callbacks.onFailFollowupSelected)
                },
            )
        }
        SettingsSection(title = stringResource(R.string.agent3_task_edit_label_on_success)) {
            SettingsDropdownRow(
                label = stringResource(R.string.agent3_task_edit_label_on_success),
                options = followupLabels,
                selectedIndex =
                    followupIds.indexOf(state.onSuccessFollowup).coerceAtLeast(0),
                onSelect = { index ->
                    followupIds.getOrNull(index)?.let(callbacks.onSuccessFollowupSelected)
                },
            )
        }
        Spacer(Modifier.padding(bottom = 72.dp))
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = RoundSyncSpacing.ExtraSmall),
    ) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = value.ifEmpty { "\u00A0" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FilterSelector(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
) {
    if (state.filters.isEmpty()) {
        Button(
            onClick = callbacks.onCreateFilter,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            Text(stringResource(R.string.add_filter))
        }
        return
    }
    val noFilter = stringResource(R.string.task_edit_filter_nofilter)
    val options = listOf(noFilter) + state.filters.map { it.title }
    val selectedIndex = state.filters.indexOfFirst { it.id == state.filterId } + 1
    val selectedFilter = state.filters.firstOrNull { it.id == state.filterId }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = RoundSyncSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { dropdownExpanded = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = options.getOrElse(selectedIndex) { noFilter },
                    modifier = Modifier.weight(1f),
                )
                Text("▾")
            }
            DropdownMenu(
                expanded = dropdownExpanded,
                onDismissRequest = { dropdownExpanded = false },
            ) {
                options.forEachIndexed { index, title ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            dropdownExpanded = false
                            val filterId =
                                if (index == 0) {
                                    null
                                } else {
                                    state.filters.getOrNull(index - 1)?.id
                                }
                            callbacks.onFilterSelected(filterId)
                        },
                    )
                }
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription =
                        stringResource(R.string.task_edit_filter_options_button),
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                if (selectedFilter != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.edit)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit_black),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            callbacks.onEditFilter(selectedFilter)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete_black),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            callbacks.onDeleteFilter(selectedFilter)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.add_filter)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        callbacks.onCreateFilter()
                    },
                )
            }
        }
    }
}
