package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

internal class RemoteFolderPickerInitializer(
    private val directory: DirectoryObject,
    private val current: MutableStateFlow<RemoteFolderPickerViewModel.UiState>,
    private val effectsChannel: Channel<RemoteFolderPickerEffect>,
    private val preparer: RemoteFolderPickerContentPreparer,
    private val names: () -> Pair<String, String>,
    private val setPendingSelection: (List<FileItem>?) -> Unit,
) {
    private data class InitialContent(
        val items: List<FileItem>,
        val loading: Boolean,
        val initialized: Boolean,
    )

    fun initialize(start: RemoteFolderPickerStartState) {
        val remoteName = names().first
        val restored = start.restored
        val path =
            restored?.path?.let { RemoteFolderPickerLogic.normalizePath(remoteName, it) }
                ?: RemoteFolderPickerLogic.normalizePath(remoteName, start.initialPath)
        val startAtRoot = restored?.startAtRoot ?: start.startAtRoot
        val restoredContent = restored?.items?.takeIf { it.isNotEmpty() }
        val searchMode = restored?.searchMode == true
        val searchString = if (searchMode) restored?.searchString else null
        val restoredSelection = restored?.selectedItems.orEmpty()

        directory.clear()
        val content = prepareInitialContent(path, restored, restoredContent, start.loadDirectory)
        if (content.initialized && searchMode && !searchString.isNullOrEmpty()) {
            initializeRestoredSearch(
                path = path,
                start = start,
                content = content,
                searchString = searchString,
                restoredSelection = restoredSelection,
            )
            return
        }
        val visibleItems =
            if (searchMode && !searchString.isNullOrEmpty()) {
                RemoteFolderPickerLogic.filterItems(content.items, searchString.orEmpty())
            } else {
                content.items
            }
        val selectedItems =
            resolveInitialSelection(content.initialized, visibleItems, restoredSelection)
        current.value =
            initialUiState(path, startAtRoot, start.sortOrder).copy(
                items = visibleItems,
                initialized = content.initialized,
                searchMode = searchMode,
                selectedItems = selectedItems,
                loading = content.loading,
                searchString = searchString,
            )
        if (content.loading) {
            effectsChannel.trySend(
                RemoteFolderPickerEffect.LoadDirectory(
                    remoteName = remoteName,
                    path = path,
                    startAtRoot = startAtRoot,
                    silent = false,
                ),
            )
        }
    }

    private fun initialUiState(
        path: String,
        startAtRoot: Boolean,
        sortOrder: Int,
    ): RemoteFolderPickerViewModel.UiState {
        val (remoteName, remoteDisplayName) = names()
        val displayState = current.value
        return RemoteFolderPickerViewModel.UiState(
            wrapFileNames = displayState.wrapFileNames,
            thumbnailsVisible = displayState.thumbnailsVisible,
            thumbnailSizeLimit = displayState.thumbnailSizeLimit,
            currentPath = path,
            pathStack = RemoteFolderPickerLogic.buildPathStack(remoteName, path),
            breadcrumbs =
                RemoteFolderPickerLogic.breadcrumbs(
                    remoteName,
                    remoteDisplayName,
                    path,
                ),
            sortOrder = sortOrder,
            startAtRoot = startAtRoot,
        )
    }

    private fun initializeRestoredSearch(
        path: String,
        start: RemoteFolderPickerStartState,
        content: InitialContent,
        searchString: String,
        restoredSelection: List<FileItem>,
    ) {
        val startAtRoot = start.restored?.startAtRoot ?: start.startAtRoot
        val visibleItems = RemoteFolderPickerLogic.filterItems(content.items, searchString)
        current.value =
            initialUiState(path, startAtRoot, start.sortOrder).copy(
                items = visibleItems,
                initialized = true,
                searchMode = true,
                selectedItems = restoredSelection.filter { it in visibleItems },
                loading = true,
                searchString = searchString,
            )
        preparer.prepareRestoredContent(
            path = path,
            items = content.items,
            initialQuery = searchString,
            sortOrder = start.sortOrder,
        ) commit@{ prepared ->
            val latest = current.value
            if (latest.currentPath != path) return@commit
            directory.setContent(prepared.sorted, refreshTimestamp = false)
            current.value =
                latest.copy(
                    items = prepared.visible,
                    initialized = true,
                    loading = false,
                    sortOrder = prepared.sortOrder,
                    selectedItems = latest.selectedItems.filter { it in prepared.visible },
                    contentRevision = latest.contentRevision + 1,
                )
        }
    }

    private fun resolveInitialSelection(
        initialized: Boolean,
        visibleItems: List<FileItem>,
        restoredSelection: List<FileItem>,
    ): List<FileItem> {
        if (initialized) {
            return restoredSelection.filter { it in visibleItems }
        }
        if (restoredSelection.isNotEmpty()) setPendingSelection(restoredSelection)
        return emptyList()
    }

    private fun prepareInitialContent(
        path: String,
        restored: RemoteFolderPickerRestoredState?,
        restoredContent: List<FileItem>?,
        loadDirectory: Boolean,
    ): InitialContent =
        if (restoredContent != null) {
            directory.set(path, restoredContent)
            InitialContent(
                items = directory.directoryContent.toList(),
                loading = false,
                initialized = true,
            )
        } else {
            directory.setPath(path)
            InitialContent(
                items = emptyList(),
                loading = if (restored == null) loadDirectory else true,
                initialized = false,
            )
        }
}
