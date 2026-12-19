package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import kotlinx.coroutines.flow.MutableStateFlow

/** Mutates picker presentation, search, sorting, selection and scroll state. */
internal class RemoteFolderPickerDisplayController(
    private val current: MutableStateFlow<RemoteFolderPickerViewModel.UiState>,
    private val content: RemoteFolderPickerContentPreparer,
) {
    fun toggleSearch() {
        val snapshot = current.value
        if (snapshot.searchMode) {
            content.searchDirContent("")
            current.value =
                current.value.copy(
                    searchMode = false,
                    searchString = null,
                )
        } else {
            current.value = snapshot.copy(searchMode = true)
        }
    }

    fun searchDirContent(search: String) = content.searchDirContent(search)

    fun sortBySelection(
        sortById: Int,
        sortOrderId: Int,
    ) = content.sortBySelection(sortById, sortOrderId)

    fun setDirectory(
        items: List<FileItem>,
        initialized: Boolean,
    ) {
        content.cancelSearch()
        content.cancelSort()
        content.cancelListing()
        val state = current.value
        current.value =
            state.copy(
                items = items.toList(),
                initialized = initialized,
                selectedItems = emptyList(),
                contentRevision = state.contentRevision + 1,
            )
    }

    fun updateDirectory(items: List<FileItem>) {
        content.cancelSearch()
        content.cancelSort()
        content.cancelListing()
        val snapshot = items.toList()
        val state = current.value
        val selectedItems =
            if (state.selectedItems.isEmpty()) {
                emptyList()
            } else {
                state.selectedItems.filter { snapshot.contains(it) }
            }
        current.value =
            state.copy(
                items = snapshot,
                initialized = true,
                selectedItems = selectedItems,
                contentRevision = state.contentRevision + 1,
            )
    }

    fun setSortedItems(items: List<FileItem>) {
        content.cancelSearch()
        content.cancelSort()
        content.cancelListing()
        val state = current.value
        current.value =
            state.copy(
                items = items.toList(),
                contentRevision = state.contentRevision + 1,
            )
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
