package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel

internal data class TaskEditorErrorPresentation(
    val messageRes: Int,
    val showReloadAction: Boolean,
)

internal fun taskEditorErrorPresentation(state: TaskEditorViewModel.UiState): TaskEditorErrorPresentation? =
    when {
        state.reloadRequired -> {
            TaskEditorErrorPresentation(
                messageRes = R.string.agent3_task_edit_conflict_reload,
                showReloadAction = true,
            )
        }

        state.errorMessageRes != null -> {
            TaskEditorErrorPresentation(
                messageRes = state.errorMessageRes,
                showReloadAction = false,
            )
        }

        else -> {
            null
        }
    }
