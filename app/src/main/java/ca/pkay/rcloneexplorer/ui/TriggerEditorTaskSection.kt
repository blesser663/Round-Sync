package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

@Composable
internal fun TriggerTaskSection(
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
            TriggerTaskUnavailable(taskError)
        } else {
            TriggerTaskPicker(
                state = state,
                callbacks = callbacks,
                taskTitles = taskTitles,
                taskError = taskError,
            )
        }
    }
}

@Composable
private fun TriggerTaskUnavailable(taskError: String?) {
    Text(
        text = taskError ?: stringResource(R.string.trigger_save_notasks),
        modifier =
            Modifier
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 8.dp)
                .semantics {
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
}

@Composable
private fun TriggerTaskPicker(
    state: TriggerEditorViewModel.UiState,
    callbacks: TriggerEditorCallbacks,
    taskTitles: List<String>,
    taskError: String?,
) {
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
