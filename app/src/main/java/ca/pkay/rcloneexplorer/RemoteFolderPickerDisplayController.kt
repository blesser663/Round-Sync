package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

/** Mutates picker presentation, search, sorting, selection and scroll state. */
internal class RemoteFolderPickerDisplayController(
    private val directory: DirectoryObject,
    private val current: MutableStateFlow<RemoteFolderPickerViewModel.UiState>,
    private val effectsChannel: Channel<RemoteFolderPickerEffect>,
) {
    fun toggleSearch() {
        val snapshot = current.value
        if (snapshot.searchMode) {
            searchDirContent("")
            current.value =
                current.value.copy(
                    searchMode = false,
                    searchString = null,
                )
        } else {
            current.value = snapshot.copy(searchMode = true)
        }
    }

    fun searchDirContent(search: String) {
        val snapshot = current.value
        val content = directory.directoryContent.toList()
        val results =
            if (search.isEmpty()) {
                content
            } else {
                RemoteFolderPickerLogic.filterItems(content, search)
            }
        val changed = snapshot.items != results
        current.value =
            snapshot.copy(
                items = results,
                searchString = search,
                selectedItems = if (changed) emptyList() else snapshot.selectedItems,
            )
    }

    fun sortBySelection(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val snapshot = current.value
        if (directory.directoryContent.isEmpty()) return
        val content = directory.directoryContent
        val updatedSortOrder =
            ExplorerSorting.sortByDialogSelection(content, sortById, sortOrderId)
        val effectiveSortOrder = updatedSortOrder ?: snapshot.sortOrder
        directory.setContent(content)
        val visibleItems =
            if (snapshot.searchMode) {
                RemoteFolderPickerLogic.filterItems(content, snapshot.searchString.orEmpty())
            } else {
                content.toList()
            }
        current.value =
            snapshot.copy(
                items = visibleItems,
                sortOrder = effectiveSortOrder,
            )
        effectsChannel.trySend(RemoteFolderPickerEffect.SaveSortOrder(effectiveSortOrder))
    }

    fun setDirectory(
        items: List<FileItem>,
        initialized: Boolean,
    ) {
        current.value =
            current.value.copy(
                items = items.toList(),
                initialized = initialized,
                selectedItems = emptyList(),
            )
    }

    fun updateDirectory(items: List<FileItem>) {
        val snapshot = items.toList()
        val state = current.value
        current.value =
            state.copy(
                items = snapshot,
                initialized = true,
                selectedItems = state.selectedItems.filter { snapshot.contains(it) },
            )
    }

    fun setSortedItems(items: List<FileItem>) {
        current.value = current.value.copy(items = items.toList())
    }

    fun setSearchMode(searchMode: Boolean) {
        current.value = current.value.copy(searchMode = searchMode)
    }

    fun setDisplaySettings(
        wrapFileNames: Boolean,
        thumbnailsVisible: Boolean,
        thumbnailSizeLimit: Long,
    ) {
        current.value =
            current.value.copy(
                wrapFileNames = wrapFileNames,
                thumbnailsVisible = thumbnailsVisible,
                thumbnailSizeLimit = thumbnailSizeLimit,
            )
    }

    fun updateSelection(transform: (List<FileItem>) -> List<FileItem>) {
        val state = current.value
        current.value = state.copy(selectedItems = transform(state.selectedItems))
    }

    fun requestScroll(position: Int) {
        val state = current.value
        current.value =
            state.copy(
                scrollPosition = position,
                scrollToken = state.scrollToken + 1,
            )
    }
}
