package ca.pkay.rcloneexplorer.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar

internal data class TriggerEditorCallbacks(
    val onTitleChange: (String) -> Unit,
    val onEnabledChange: (Boolean) -> Unit,
    val onTypeSelected: (Int) -> Unit,
    val onIntervalSelected: (Int) -> Unit,
    val onTimeChange: (Int, Int) -> Unit,
    val onWeekdayChange: (Int, Boolean) -> Unit,
    val onTargetTaskSelected: (Long) -> Unit,
    val onSave: () -> Unit,
)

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
            RoundSyncTopAppBar(
                title = stringResource(R.string.title_activity_trigger),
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
                    contentDescription =
                        stringResource(R.string.save_trigger_button_description),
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
            TriggerEditorContent(
                state = state,
                callbacks = callbacks,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TriggerEditorContent(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    val typeOptions = stringArrayResource(R.array.triggerTypeItems).toList()
    val intervalOptions = stringArrayResource(R.array.triggerIntervals).toList()
    val taskTitles = state.tasks.map { it.title.ifBlank { it.id.toString() } }

    SettingsPage(modifier = modifier) {
        SettingsSection(title = stringResource(R.string.trigger_name)) {
            SettingsOutlinedTextField(
                label = stringResource(R.string.trigger_name),
                value = state.title,
                onValueChange = callbacks.onTitleChange,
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
                selectedIndex =
                    if (state.type == Trigger.TRIGGER_TYPE_INTERVAL) 1 else 0,
                onSelect = callbacks.onTypeSelected,
            )
        }

        if (state.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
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
                        onCheckedChange = { checked ->
                            callbacks.onWeekdayChange(day, checked)
                        },
                    )
                }
            }
            SettingsSection(title = stringResource(R.string.time)) {
                val context = LocalContext.current
                val timeLabel = formatTriggerTime(context, state.time)
                var showTimeDialog by remember { mutableStateOf(false) }
                SettingsActionRow(
                    title = stringResource(R.string.trigger_time_label),
                    summary = timeLabel,
                    onClick = { showTimeDialog = true },
                )
                if (showTimeDialog) {
                    val timePickerState =
                        rememberTimePickerState(
                            initialHour = state.time / 60,
                            initialMinute = state.time % 60,
                            is24Hour = DateFormat.is24HourFormat(context),
                        )
                    AlertDialog(
                        onDismissRequest = { showTimeDialog = false },
                        title = { Text(stringResource(R.string.time)) },
                        text = {
                            TimePicker(state = timePickerState)
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showTimeDialog = false
                                    callbacks.onTimeChange(
                                        timePickerState.hour,
                                        timePickerState.minute,
                                    )
                                },
                            ) {
                                Text(stringResource(R.string.select))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showTimeDialog = false }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }
            }
        } else {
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

        SettingsSection(title = stringResource(R.string.task_to_run)) {
            if (state.tasks.isEmpty()) {
                Text(
                    text = stringResource(R.string.trigger_save_notasks),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                SettingsDropdownRow(
                    label = stringResource(R.string.task_to_run),
                    options = taskTitles,
                    selectedIndex =
                        state.tasks.indexOfFirst { it.id == state.targetTaskId }.coerceAtLeast(0),
                    onSelect = { index ->
                        state.tasks.getOrNull(index)?.let { task ->
                            callbacks.onTargetTaskSelected(task.id)
                        }
                    },
                )
            }
        }

        Spacer(Modifier.padding(bottom = 72.dp))
    }
}
