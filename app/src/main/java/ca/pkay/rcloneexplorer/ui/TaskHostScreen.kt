package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.shell.ShellActionItem

internal const val TASK_HOST_TOP_BAR_HEIGHT_DP = 64

internal data class TaskHostPickerState(
    val showing: Boolean = false,
    val title: String = "",
    val actions: List<ShellActionItem> = emptyList(),
    val searchMode: Boolean = false,
    val searchQuery: String = "",
    val searchFocusRequest: Int = 0,
)

internal data class TaskHostCallbacks(
    val onEditorBack: () -> Unit,
    val onPickerBack: () -> Unit,
    val onPickerAction: (Int) -> Unit,
    val onPickerTopBarHeightChanged: (Int) -> Unit,
    val onPickerSearchQueryChange: (String) -> Unit = {},
    val onPickerSearchClear: () -> Unit = {},
)

/**
 * Host-level chrome for the task editor. The editor stays composed underneath the remote folder
 * picker overlay so scroll position and expanded menus survive picker round trips, while
 * semantics and focus are isolated from the editor for as long as the picker is active.
 */
@Composable
internal fun TaskHostScreen(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    picker: TaskHostPickerState,
    hostCallbacks: TaskHostCallbacks,
) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(picker.showing) {
        if (picker.showing) {
            focusManager.clearFocus(force = true)
        }
    }
    val editorModifier =
        if (picker.showing) {
            Modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .focusProperties { canFocus = false }
        } else {
            Modifier.fillMaxSize()
        }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(modifier = editorModifier) {
            TaskEditorScreen(
                state = state,
                callbacks = callbacks,
                onBack = hostCallbacks.onEditorBack,
            )
        }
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
                search =
                    HostSearchState(
                        visible = picker.searchMode,
                        query = picker.searchQuery,
                        onQueryChange = hostCallbacks.onPickerSearchQueryChange,
                        onClearClick = hostCallbacks.onPickerSearchClear,
                        focusRequest = picker.searchFocusRequest,
                    ),
            )
        }
    }
}
