package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Single-writer immutable state holder shared by the explorer collaborators. */
internal class ExplorerStateStore {
    private val mutableState = MutableStateFlow(ExplorerUiState())
    val flow: StateFlow<ExplorerUiState> = mutableState.asStateFlow()

    fun current(): ExplorerUiState = mutableState.value

    fun set(state: ExplorerUiState) {
        mutableState.value = state
    }

    fun update(transform: (ExplorerUiState) -> ExplorerUiState) {
        mutableState.value = transform(mutableState.value)
    }
}
