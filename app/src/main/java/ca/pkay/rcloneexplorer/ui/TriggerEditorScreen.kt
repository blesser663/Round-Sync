package ca.pkay.rcloneexplorer.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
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

private const val MIN_DIAL_TIME_PICKER_HEIGHT_DP = 640

internal fun shouldUseCompactTimeInput(screenHeightDp: Int): Boolean = screenHeightDp < MIN_DIAL_TIME_PICKER_HEIGHT_DP

@Composable
internal fun TriggerEditorScreen(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    onBack: () -> Unit,
) {
    val canSave = !state.loading && !state.saving
    val validationMessage = state.validationMessageRes?.let { stringResource(it) }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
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
        bottomBar = {
            EditorSaveBar(
                label = stringResource(R.string.save_trigger_button_description),
                enabled = canSave,
                onClick = callbacks.onSave,
                validationMessage = validationMessage,
            )
        },
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
    ) { padding ->
        if (state.loading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.trigger_editor_loading),
                modifier =
                    Modifier
                        .padding(padding)
                        .consumeWindowInsets(padding),
            )
        } else {
            TriggerEditorContent(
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
                iconRes = R.drawable.ic_twotone_error_24,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TriggerBasicsSection(
            state = state,
            callbacks = callbacks,
            typeOptions = typeOptions,
        )
        if (state.type == Trigger.TRIGGER_TYPE_SCHEDULE) {
            TriggerTimeSection(state = state, callbacks = callbacks)
            TriggerWeekdaySection(state = state, callbacks = callbacks)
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
        Spacer(Modifier.height(RoundSyncSpacing.Medium))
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
            errorText = titleError,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriggerWeekdaySection(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
) {
    SettingsSection(title = stringResource(R.string.trigger_label_weekdays)) {
        val weekdays =
            listOf(
                Triple(Trigger.TRIGGER_DAY_MON, R.string.weekday_shorthand_mon, R.string.monday),
                Triple(Trigger.TRIGGER_DAY_TUE, R.string.weekday_shorthand_tue, R.string.tuesday),
                Triple(Trigger.TRIGGER_DAY_WED, R.string.weekday_shorthand_wed, R.string.wednesday),
                Triple(Trigger.TRIGGER_DAY_THU, R.string.weekday_shorthand_thur, R.string.thursday),
                Triple(Trigger.TRIGGER_DAY_FRI, R.string.weekday_shorthand_fri, R.string.friday),
                Triple(Trigger.TRIGGER_DAY_SAT, R.string.weekday_shorthand_sat, R.string.saturday),
                Triple(Trigger.TRIGGER_DAY_SUN, R.string.weekday_shorthand_sun, R.string.sunday),
            )
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraSmall),
        ) {
            weekdays.forEach { (day, shortLabelRes, fullLabelRes) ->
                val checked = ((state.weekdaysMask shr day) and 1) == 1
                val fullLabel = stringResource(fullLabelRes)
                FilterChip(
                    selected = checked,
                    onClick = { callbacks.onWeekdayChange(day, !checked) },
                    modifier = Modifier.semantics { contentDescription = fullLabel },
                    label = {
                        Text(
                            text = stringResource(shortLabelRes),
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    },
                )
            }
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
        TriggerTimeSummaryRow(
            timeText = formatTriggerTime(context, state.time),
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
    if (shouldUseCompactTimeInput(LocalConfiguration.current.screenHeightDp)) {
        CompactTimeInputDialog(
            state = timePickerState,
            onDismiss = onDismiss,
            onConfirm = { onConfirm(timePickerState.hour, timePickerState.minute) },
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.time)) },
            text = {
                // The dialog window is narrower than the Material horizontal dial layout.
                TimePicker(
                    state = timePickerState,
                    layoutType = TimePickerLayoutType.Vertical,
                )
            },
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
