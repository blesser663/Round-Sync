package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar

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
    val canSave =
        !state.loading &&
            !state.saving &&
            !state.reloadRequired &&
            state.remotes.isNotEmpty()
    Scaffold(
        topBar = {
            Column {
                RoundSyncTopAppBar(
                    title = stringResource(R.string.title_activity_task),
                    onBack = onBack,
                )
                if (state.saving) {
                    val savingLabel = stringResource(R.string.task_editor_saving)
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = savingLabel },
                    )
                }
            }
        },
        floatingActionButton = {
            TaskSaveButton(
                canSave = canSave,
                onSave = callbacks.onSave,
                modifier = Modifier.imePadding(),
            )
        },
    ) { padding ->
        if (state.loading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.task_editor_loading),
                modifier = Modifier.padding(padding),
            )
        } else {
            TaskEditorContent(
                state = state,
                callbacks = callbacks,
                modifier =
                    Modifier
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding(),
            )
        }
    }
}

@Composable
private fun TaskSaveButton(
    canSave: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SaveActionFab(
        enabled = canSave,
        onClick = onSave,
        contentDescription = stringResource(R.string.save),
        modifier = modifier,
    )
}

@Composable
private fun TaskEditorContent(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val directionOptions =
        remember(context, state.direction) {
            taskDirectionOptions(
                currentDirection = state.direction,
                standardLabels = SyncDirectionObject.getOptionsArray(context).toList(),
                bidirectionalLabel = context.getString(R.string.bisync),
            )
        }
    val remoteNames = remember(state.remotes) { state.remotes.map { it.name } }

    SettingsPage(modifier = modifier) {
        taskEditorErrorPresentation(state)?.let { error ->
            val reloadAction: (@Composable () -> Unit)? =
                if (error.showReloadAction) {
                    {
                        RoundSyncButton(
                            text = stringResource(R.string.agent3_task_edit_conflict_reload_action),
                            onClick = callbacks.onReload,
                            style = RoundSyncButtonStyle.Outlined,
                        )
                    }
                } else {
                    null
                }
            RoundSyncBanner(
                text = stringResource(error.messageRes),
                tone = RoundSyncBannerTone.Error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                action = reloadAction,
            )
        }
        TaskBasicsSection(state = state, callbacks = callbacks)
        TaskDirectionSection(
            state = state,
            callbacks = callbacks,
            directionOptions = directionOptions,
        )
        TaskPathsSection(
            state = state,
            callbacks = callbacks,
            remoteNames = remoteNames,
        )
        TaskFilterSection(state = state, callbacks = callbacks)
        TaskFollowupSections(
            state = state,
            callbacks = callbacks,
            validationMessageRes = state.validationMessageRes,
        )
        Spacer(Modifier.padding(bottom = 72.dp))
    }
}

@Composable
private fun TaskBasicsSection(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
) {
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
            modifier =
                Modifier.padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = 8.dp,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TaskDirectionSection(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    directionOptions: List<TaskDirectionOption>,
) {
    SettingsSection(title = stringResource(R.string.task_edit_label_direction)) {
        SettingsDropdownRow(
            label = stringResource(R.string.task_edit_label_direction),
            options = directionOptions.map { it.label },
            selectedIndex = taskDirectionSelectedIndex(directionOptions, state.direction),
            onSelect = { index ->
                directionOptions.getOrNull(index)?.let { option ->
                    callbacks.onDirectionSelected(option.direction)
                }
            },
        )
        Text(
            text = stringResource(taskDirectionDescriptionRes(state.direction)),
            modifier =
                Modifier.padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = 8.dp,
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TaskPathsSection(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    remoteNames: List<String>,
) {
    val validationMessageRes = state.validationMessageRes
    val localError =
        if (validationMessageRes == R.string.task_data_validation_error_no_local_path) {
            stringResource(validationMessageRes)
        } else {
            null
        }
    val remoteError =
        if (validationMessageRes == R.string.task_data_validation_error_no_remote_path ||
            validationMessageRes == R.string.task_data_validation_error_reselect_remote_path
        ) {
            stringResource(validationMessageRes)
        } else {
            null
        }
    SettingsSection(title = stringResource(R.string.task_edit_label_local)) {
        PickerField(
            label = stringResource(R.string.task_edit_hint_local),
            value = state.localPath,
            onClick = callbacks.onLocalPathClick,
            errorText = localError,
        )
    }
    SettingsSection(title = stringResource(R.string.task_edit_label_remote)) {
        if (state.remotes.isEmpty()) {
            Text(
                text = stringResource(R.string.agent3_task_edit_no_remotes),
                modifier =
                    Modifier.padding(
                        horizontal = RoundSyncSpacing.CardHorizontal,
                        vertical = 8.dp,
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            SettingsDropdownRow(
                label = stringResource(R.string.task_edit_label_remote),
                options = remoteNames,
                selectedIndex = remoteNames.indexOf(state.remoteId).coerceAtLeast(0),
                onSelect = { index ->
                    remoteNames.getOrNull(index)?.let(callbacks.onRemoteSelected)
                },
            )
            PickerField(
                label = stringResource(R.string.task_edit_hint_remote),
                value = state.remotePath,
                onClick = callbacks.onRemotePathClick,
                errorText = remoteError,
            )
        }
    }
}

@Composable
private fun TaskFilterSection(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
) {
    SettingsSection(title = stringResource(R.string.task_edit_label_filter)) {
        FilterSelector(state = state, callbacks = callbacks)
        Text(
            text = stringResource(R.string.task_edit_description_filter),
            modifier =
                Modifier.padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = 8.dp,
                ),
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
}

@Composable
private fun TaskFollowupSections(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    validationMessageRes: Int?,
) {
    val selectableTasks = state.tasks.filter { it.id != state.currentTaskId }
    val followupIds = listOf(-1L) + selectableTasks.map { it.id }
    val followupLabels =
        listOf(stringResource(R.string.agent3_task_edit_followup_none)) +
            selectableTasks.map { it.title }
    SettingsSection(title = stringResource(R.string.agent3_task_edit_label_on_failure)) {
        SettingsDropdownRow(
            label = stringResource(R.string.agent3_task_edit_label_on_failure),
            options = followupLabels,
            selectedIndex = followupIds.indexOf(state.onFailFollowup).coerceAtLeast(0),
            onSelect = { index ->
                followupIds.getOrNull(index)?.let(callbacks.onFailFollowupSelected)
            },
        )
    }
    SettingsSection(title = stringResource(R.string.agent3_task_edit_label_on_success)) {
        SettingsDropdownRow(
            label = stringResource(R.string.agent3_task_edit_label_on_success),
            options = followupLabels,
            selectedIndex = followupIds.indexOf(state.onSuccessFollowup).coerceAtLeast(0),
            onSelect = { index ->
                followupIds.getOrNull(index)?.let(callbacks.onSuccessFollowupSelected)
            },
        )
    }
    if (validationMessageRes == R.string.agent3_task_edit_followup_cycle) {
        val message = stringResource(validationMessageRes)
        Text(
            text = message,
            modifier =
                Modifier
                    .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 4.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        error(message)
                    },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
    errorText: String? = null,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = RoundSyncSpacing.ExtraSmall,
                ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoundSyncSpacing.FieldMinHeight)
                    .semantics {
                        if (errorText != null) {
                            error(errorText)
                        }
                    },
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value.ifEmpty { "\u00A0" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                modifier =
                    Modifier
                        .padding(horizontal = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
