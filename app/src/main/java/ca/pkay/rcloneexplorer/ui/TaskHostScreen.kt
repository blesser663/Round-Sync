package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.shell.ShellActionItem

/**
 * Host-level chrome for the task editor. The editor is a full Compose screen, while the
 * remote folder picker is a fragment rendered by the host below this Compose top bar.
 */
@Composable
internal fun TaskHostScreen(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
    showingPicker: Boolean,
    pickerTitle: String,
    pickerActions: List<ShellActionItem>,
    onEditorBack: () -> Unit,
    onPickerBack: () -> Unit,
    onPickerAction: (Int) -> Unit,
    onPickerTopBarHeightChanged: (Int) -> Unit,
) {
    if (showingPicker) {
        Column(modifier = Modifier.fillMaxSize()) {
            HostTopAppBar(
                title = pickerTitle,
                onBack = onPickerBack,
                modifier = Modifier.onSizeChanged { onPickerTopBarHeightChanged(it.height) },
                menu =
                    HostTopBarMenu(
                        items = pickerActions,
                        onSelected = onPickerAction,
                    ),
            )
            Spacer(modifier = Modifier.weight(1f))
        }
    } else {
        TaskEditorScreen(
            state = state,
            callbacks = callbacks,
            onBack = onEditorBack,
        )
    }
}
