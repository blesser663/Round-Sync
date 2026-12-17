package ca.pkay.rcloneexplorer.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar

internal fun intervalSelectionIndex(time: Int): Int =
    TriggerEditorViewModel.INTERVAL_OPTIONS
        .indexOf(time)
        .takeIf { it >= 0 }
        ?: 2

@Composable
internal fun TriggerEditorScreen(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    onBack: () -> Unit,
) {
    val canSave = !state.loading && !state.saving
    Scaffold(
        topBar = {
            Column {
                RoundSyncTopAppBar(
                    title = stringResource(R.string.title_activity_trigger),
                    onBack = onBack,
                )
                if (state.saving) {
                    val savingLabel = stringResource(R.string.trigger_editor_saving)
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
            TriggerSaveButton(
                canSave = canSave,
                onSave = callbacks.onSave,
                modifier = Modifier.imePadding(),
            )
        },
    ) { padding ->
        if (state.loading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.trigger_editor_loading),
                modifier = Modifier.padding(padding),
            )
        } else {
            TriggerEditorContent(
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
private fun TriggerSaveButton(
    canSave: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SaveActionFab(
        enabled = canSave,
        onClick = onSave,
        contentDescription = stringResource(R.string.save_trigger_button_description),
        modifier = modifier,
    )
}

@Composable
private fun TriggerEditorContent(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val typeOptions =
        remember(context) {
            context.resources.getStringArray(R.array.triggerTypeItems).toList()
        }
    val intervalOptions =
        remember(context) {
            context.resources.getStringArray(R.array.triggerIntervals).toList()
        }
    val taskTitles =
        remember(state.tasks) {
            state.tasks.map { it.title.ifBlank { it.id.toString() } }
        }

    SettingsPage(modifier = modifier) {
        state.errorMessageRes?.let { errorMessageRes ->
            RoundSyncBanner(
                text = stringResource(errorMessageRes),
                tone = RoundSyncBannerTone.Error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TriggerBasicsSection(
            state = state,
            callbacks = callbacks,
            typeOptions = typeOptions,
        )
        if (state.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            TriggerWeekdaySection(state = state, callbacks = callbacks)
            TriggerTimeSection(state = state, callbacks = callbacks)
        } else {
            TriggerIntervalSection(
                state = state,
                callbacks = callbacks,
                intervalOptions = intervalOptions,
            )
        }
        TriggerTaskSection(
            state = state,
            callbacks = callbacks,
            taskTitles = taskTitles,
            validationMessageRes = state.validationMessageRes,
        )
        Spacer(Modifier.padding(bottom = 72.dp))
    }
}

@Composable
private fun TriggerBasicsSection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    typeOptions: List<String>,
) {
    val validationMessageRes = state.validationMessageRes
    val titleError =
        if (validationMessageRes == R.string.trigger_save_notitle) {
            stringResource(validationMessageRes)
        } else {
            null
        }
    SettingsSection(title = stringResource(R.string.settings_header_general)) {
        SettingsOutlinedTextField(
            label = stringResource(R.string.trigger_name),
            value = state.title,
            onValueChange = callbacks.onTitleChange,
            isError = titleError != null,
            supportingText = titleError,
        )
        SettingsToggleRow(
            title = stringResource(R.string.is_this_trigger_enabled),
            summary = null,
            checked = state.enabled,
            onCheckedChange = callbacks.onEnabledChange,
        )
        SettingsDropdownRow(
            label = stringResource(R.string.title_activity_trigger),
            options = typeOptions,
            selectedIndex = if (state.type == Trigger.TRIGGER_TYPE_INTERVAL) 1 else 0,
            onSelect = callbacks.onTypeSelected,
        )
    }
}

@Composable
private fun TriggerWeekdaySection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
) {
    SettingsSection(title = stringResource(R.string.trigger_label_weekdays)) {
        val weekdays =
            listOf(
                Trigger.TRIGGER_DAY_MON to R.string.monday,
                Trigger.TRIGGER_DAY_TUE to R.string.tuesday,
                Trigger.TRIGGER_DAY_WED to R.string.wednesday,
                Trigger.TRIGGER_DAY_THU to R.string.thursday,
                Trigger.TRIGGER_DAY_FRI to R.string.friday,
                Trigger.TRIGGER_DAY_SAT to R.string.saturday,
                Trigger.TRIGGER_DAY_SUN to R.string.sunday,
            )
        weekdays.forEach { (day, labelRes) ->
            SettingsToggleRow(
                title = stringResource(labelRes),
                summary = null,
                checked = ((state.weekdaysMask shr day) and 1) == 1,
                onCheckedChange = { checked -> callbacks.onWeekdayChange(day, checked) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TriggerTimeSection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
) {
    val context = LocalContext.current
    var showTimeDialog by remember { mutableStateOf(false) }
    SettingsSection(title = stringResource(R.string.time)) {
        SettingsActionRow(
            title = stringResource(R.string.trigger_time_label),
            summary = formatTriggerTime(context, state.time),
            onClick = { showTimeDialog = true },
        )
        if (showTimeDialog) {
            TriggerTimeDialog(
                context = context,
                time = state.time,
                onDismiss = { showTimeDialog = false },
                onConfirm = { hour, minute ->
                    showTimeDialog = false
                    callbacks.onTimeChange(hour, minute)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TriggerTimeDialog(
    context: android.content.Context,
    time: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    val timePickerState =
        rememberTimePickerState(
            initialHour = time / 60,
            initialMinute = time % 60,
            is24Hour = DateFormat.is24HourFormat(context),
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.time)) },
        text = { TimePicker(state = timePickerState) },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(timePickerState.hour, timePickerState.minute) },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.select),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun TriggerIntervalSection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    intervalOptions: List<String>,
) {
    SettingsSection(title = stringResource(R.string.task_interval)) {
        SettingsDropdownRow(
            label = stringResource(R.string.task_interval),
            options = intervalOptions,
            selectedIndex = intervalSelectionIndex(state.time),
            onSelect = { index ->
                TriggerEditorViewModel.INTERVAL_OPTIONS
                    .getOrNull(index)
                    ?.let(callbacks.onIntervalSelected)
            },
        )
    }
}

@Composable
private fun TriggerTaskSection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    taskTitles: List<String>,
    validationMessageRes: Int?,
) {
    val taskError =
        if (validationMessageRes == R.string.trigger_save_notasks) {
            stringResource(validationMessageRes)
        } else {
            null
        }
    SettingsSection(title = stringResource(R.string.task_to_run)) {
        if (state.tasks.isEmpty()) {
            Text(
                text = taskError ?: stringResource(R.string.trigger_save_notasks),
                modifier =
                    Modifier.semantics {
                        if (taskError != null) {
                            liveRegion = LiveRegionMode.Polite
                        }
                    },
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (taskError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        } else {
            val hasSelection = state.tasks.any { it.id == state.targetTaskId }
            val options =
                if (hasSelection) {
                    taskTitles
                } else {
                    listOf(stringResource(R.string.select)) + taskTitles
                }
            SettingsDropdownRow(
                label = stringResource(R.string.task_to_run),
                options = options,
                selectedIndex =
                    if (hasSelection) {
                        state.tasks.indexOfFirst { it.id == state.targetTaskId }
                    } else {
                        0
                    },
                onSelect = { index ->
                    val taskIndex = if (hasSelection) index else index - 1
                    state.tasks.getOrNull(taskIndex)?.let { task ->
                        callbacks.onTargetTaskSelected(task.id)
                    }
                },
            )
            if (taskError != null) {
                Text(
                    text = taskError,
                    modifier =
                        Modifier
                            .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
