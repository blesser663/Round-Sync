package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class RemoteFolderPickerViewModel : ViewModel() {
    data class UiState(
        val items: List<FileItem> = emptyList(),
        val initialized: Boolean = false,
        val searchMode: Boolean = false,
        val wrapFileNames: Boolean = true,
        val thumbnailsVisible: Boolean = false,
        val thumbnailSizeLimit: Long = SettingsSnapshot().thumbnailSizeLimit,
        val selectedItems: List<FileItem> = emptyList(),
        val scrollPosition: Int? = null,
        val scrollToken: Int = 0,
    ) {
        val hasSelection: Boolean
            get() = selectedItems.isNotEmpty()
    }

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    fun setDirectory(items: List<FileItem>) {
        current.value =
            current.value.copy(
                items = items.toList(),
                initialized = true,
                selectedItems = emptyList(),
            )
    }

    fun clearDirectory() {
        current.value =
            current.value.copy(
                items = emptyList(),
                initialized = false,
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

    fun setWrapFileNames(wrapFileNames: Boolean) {
        current.value = current.value.copy(wrapFileNames = wrapFileNames)
    }

    fun setThumbnailsVisible(thumbnailsVisible: Boolean) {
        current.value = current.value.copy(thumbnailsVisible = thumbnailsVisible)
    }

    fun setThumbnailSizeLimit(thumbnailSizeLimit: Long) {
        current.value = current.value.copy(thumbnailSizeLimit = thumbnailSizeLimit)
    }

    fun toggleSelection(item: FileItem) {
        val selected = current.value.selectedItems.toMutableList()
        if (!selected.remove(item)) {
            selected.add(item)
        }
        current.value = current.value.copy(selectedItems = selected)
    }

    fun setSelection(items: List<FileItem>) {
        current.value = current.value.copy(selectedItems = items.toList())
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
