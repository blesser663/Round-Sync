package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.shell.ShellActionItem

internal const val TASK_HOST_TOP_BAR_HEIGHT_DP = 64

internal data class TaskHostPickerState(
    val showing: Boolean = false,
    val title: String = "",
    val actions: List<ShellActionItem> = emptyList(),
)

internal data class TaskHostCallbacks(
    val onEditorBack: () -> Unit,
    val onPickerBack: () -> Unit,
    val onPickerAction: (Int) -> Unit,
    val onPickerTopBarHeightChanged: (Int) -> Unit,
)

/**
 * Host-level chrome for the task editor. The editor stays composed underneath the remote folder
 * picker overlay so scroll position, expanded menus and focus survive picker round trips.
 */
@Composable
internal fun TaskHostScreen(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    picker: TaskHostPickerState,
    hostCallbacks: TaskHostCallbacks,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        TaskEditorScreen(
            state = state,
            callbacks = callbacks,
            onBack = hostCallbacks.onEditorBack,
        )
        if (picker.showing) {
            HostTopAppBar(
                title = picker.title,
                onBack = hostCallbacks.onPickerBack,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .onSizeChanged { hostCallbacks.onPickerTopBarHeightChanged(it.height) },
                menu =
                    HostTopBarMenu(
                        items = picker.actions,
                        onSelected = hostCallbacks.onPickerAction,
                    ),
            )
        }
    }
}
