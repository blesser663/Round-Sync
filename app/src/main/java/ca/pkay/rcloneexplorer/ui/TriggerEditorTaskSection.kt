package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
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
    if (taskError != null) {
        InlineTaskError(text = taskError)
        return
    }
    Text(
        text = stringResource(R.string.trigger_save_notasks),
        modifier =
            Modifier.padding(
                horizontal = RoundSyncSpacing.CardHorizontal,
                vertical = 8.dp,
            ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        InlineTaskError(text = taskError, modifier = Modifier.padding(vertical = 2.dp))
    }
}

@Composable
private fun InlineTaskError(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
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
            text = text,
            modifier =
                Modifier
                    .weight(1f)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        error(text)
                    },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
