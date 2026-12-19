package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerUiState

/**
 * Owns selection and move-mode state transitions plus the deferred selection
 * reconciliation used while restored search content is still filtering.
 */
@Suppress("TooManyFunctions")
internal class ExplorerSelectionController {
    private var deferredRestoredSelection: List<FileItem>? = null

    fun deferRestoredSelection(items: List<FileItem>) {
        deferredRestoredSelection = items.toList()
    }

    fun clearDeferred() {
        deferredRestoredSelection = null
    }

    fun deferredSelectionOrNull(): List<FileItem>? = deferredRestoredSelection

    fun consumeDeferredSelection(visible: List<FileItem>): List<FileItem>? {
        val selected = deferredRestoredSelection ?: return null
        deferredRestoredSelection = null
        return filterSelectionByIdentity(selected, visible)
    }

    fun filterSelectionByIdentity(
        selected: List<FileItem>,
        visible: List<FileItem>,
    ): List<FileItem> {
        if (selected.isEmpty()) return emptyList()
        val byIdentity = visible.associateBy(ExplorerLogic::identity)
        return selected.mapNotNull { byIdentity[ExplorerLogic.identity(it)] }
    }

    fun toggle(
        state: ExplorerUiState,
        item: FileItem,
    ): ExplorerUiState {
        if (state.moveMode) return state
        noteSelectionInteraction()
        val selected = state.selectedItems.toMutableList()
        if (!selected.remove(item)) {
            selected.add(item)
        }
        return state.copy(selectedItems = selected)
    }

    fun selectAll(state: ExplorerUiState): ExplorerUiState {
        if (state.moveMode) return state
        noteSelectionInteraction()
        val selected =
            if (state.selectedItems.size == state.items.size) {
                emptyList()
            } else {
                state.items.toList()
            }
        return state.copy(selectedItems = selected)
    }

    fun clearSelection(state: ExplorerUiState): ExplorerUiState {
        noteSelectionInteraction()
        if (state.selectedItems.isEmpty()) return state
        return state.copy(selectedItems = emptyList())
    }

    fun startMove(
        state: ExplorerUiState,
        items: List<FileItem>,
    ): ExplorerUiState {
        if (items.isEmpty()) return state
        noteSelectionInteraction()
        return state.copy(
            selectedItems = emptyList(),
            moveMode = true,
            moveItems = items.toList(),
            moveStartPath = state.currentPath,
        )
    }

    fun cancelMoveFields(
        state: ExplorerUiState,
        clearStartPath: Boolean,
    ): ExplorerUiState =
        state.copy(
            selectedItems = emptyList(),
            moveMode = false,
            moveItems = emptyList(),
            moveStartPath = if (clearStartPath) null else state.moveStartPath,
        )

    fun confirmMoveFields(state: ExplorerUiState): ExplorerUiState? {
        if (!state.moveConfirmEnabled) return null
        return state.copy(
            selectedItems = emptyList(),
            moveMode = false,
            moveItems = emptyList(),
            moveStartPath = null,
        )
    }

    private fun noteSelectionInteraction() {
        deferredRestoredSelection = null
    }
}
