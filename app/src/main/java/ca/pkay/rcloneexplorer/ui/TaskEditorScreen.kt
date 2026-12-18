package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
    val validationMessage = state.validationMessageRes?.let { stringResource(it) }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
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
        bottomBar = {
            EditorSaveBar(
                label = stringResource(R.string.save),
                enabled = canSave,
                onClick = callbacks.onSave,
                validationMessage = validationMessage,
            )
        },
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
    ) { padding ->
        if (state.loading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.task_editor_loading),
                modifier =
                    Modifier
                        .padding(padding)
                        .consumeWindowInsets(padding),
            )
        } else {
            TaskEditorContent(
                state = state,
                callbacks = callbacks,
                modifier =
                    Modifier
                        .padding(padding)
                        .consumeWindowInsets(padding),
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
                iconRes = R.drawable.ic_twotone_error_24,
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
        Spacer(Modifier.height(RoundSyncSpacing.Medium))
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
        FormNote(
            text = stringResource(taskDirectionDescriptionRes(state.direction)),
            iconRes = R.drawable.ic_info_outline,
        )
    }
}

@Composable
private fun FormNote(
    text: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = 6.dp,
                ),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp).size(18.dp),
            )
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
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
            iconRes = R.drawable.ic_sd_storage,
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
                iconRes = R.drawable.ic_folder_open,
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
                    vertical = 4.dp,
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
        FollowupCycleError(stringResource(validationMessageRes))
    }
}

@Composable
private fun FollowupCycleError(message: String) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_twotone_error_24),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 1.dp).size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = message,
            modifier =
                Modifier
                    .weight(1f)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        error(message)
                    },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
