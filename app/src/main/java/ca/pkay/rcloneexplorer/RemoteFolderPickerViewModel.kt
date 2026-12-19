@file:Suppress("LargeClass", "TooManyFunctions")

package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerLogic
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerRestoredState
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerStartState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

class RemoteFolderPickerViewModel(
    private val sortDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val searchDebounceMillis: Long = DEFAULT_SEARCH_DEBOUNCE_MILLIS,
    scope: CoroutineScope? = null,
) : ViewModel() {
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
        val currentPath: String = "",
        val pathStack: List<String> = emptyList(),
        val breadcrumbs: List<ca.pkay.rcloneexplorer.ui.RemoteFolderPickerBreadcrumb> = emptyList(),
        val loading: Boolean = false,
        val creatingFolder: Boolean = false,
        val directoryError: Boolean = false,
        val searchString: String? = null,
        val sortOrder: Int = 0,
        val startAtRoot: Boolean = false,
    ) {
        val hasSelection: Boolean
            get() = selectedItems.isNotEmpty()
    }

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<RemoteFolderPickerEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private val directory = DirectoryObject()
    private val directoryPositions = mutableMapOf<String, Int>()
    private var initialized = false
    private var remoteName = ""
    private var remoteDisplayName = ""
    private var pendingSelection: List<FileItem>? = null
    private var needsRefresh = false
    private var lastHandledListing: DirectoryViewModel.Listing? = null
    private val display =
        RemoteFolderPickerDisplayController(
            directory = directory,
            current = current,
            effectsChannel = effectsChannel,
            scope = scope ?: viewModelScope,
            sortDispatcher = sortDispatcher,
            searchDebounceMillis = searchDebounceMillis,
        )

    /** Returns false when the same completed listing is replayed after view recreation. */
    fun claimListing(listing: DirectoryViewModel.Listing): Boolean {
        if (listing === lastHandledListing) return false
        lastHandledListing = listing
        return true
    }

    private data class InitialContent(
        val items: List<FileItem>,
        val loading: Boolean,
        val initialized: Boolean,
    )

    fun initialize(start: RemoteFolderPickerStartState) {
        if (initialized) return
        initialized = true
        remoteName = start.remoteName
        remoteDisplayName = start.remoteDisplayName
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
                startAtRoot = startAtRoot,
                content = content,
                searchString = searchString,
                restoredSelection = restoredSelection,
                sortOrder = start.sortOrder,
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
    ): UiState {
        val displayState = current.value
        return UiState(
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

    @Suppress("LongParameterList")
    private fun initializeRestoredSearch(
        path: String,
        startAtRoot: Boolean,
        content: InitialContent,
        searchString: String,
        restoredSelection: List<FileItem>,
        sortOrder: Int,
    ) {
        current.value =
            initialUiState(path, startAtRoot, sortOrder).copy(
                items = emptyList(),
                initialized = false,
                searchMode = true,
                selectedItems = restoredSelection,
                loading = true,
                searchString = searchString,
            )
        display.prepareRestoredContent(
            path = path,
            items = content.items,
            initialQuery = searchString,
            sortOrder = sortOrder,
        ) commit@{ prepared ->
            val latest = current.value
            if (latest.currentPath != path) return@commit
            directory.set(path, prepared.sorted)
            current.value =
                latest.copy(
                    items = prepared.visible,
                    initialized = true,
                    loading = false,
                    sortOrder = prepared.sortOrder,
                    selectedItems = restoredSelection.filter { it in prepared.visible },
                )
        }
    }

    private fun resolveInitialSelection(
        initialized: Boolean,
        visibleItems: List<FileItem>,
        restoredSelection: List<FileItem>,
    ): List<FileItem> =
        if (initialized) {
            restoredSelection.filter { it in visibleItems }
        } else {
            if (restoredSelection.isNotEmpty()) pendingSelection = restoredSelection
            emptyList()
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

    fun onStart() {
        if (!initialized) return
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        if (needsRefresh) {
            needsRefresh = false
            if (!snapshot.loading) {
                reloadCurrent(silent = true)
            }
        } else if (!snapshot.loading && !directory.isContentValid(snapshot.currentPath)) {
            reloadCurrent(silent = true)
        }
    }

    fun onItemClicked(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = current.value
        if (snapshot.hasSelection) {
            toggleSelection(item)
        } else if (item.isDir) {
            openDirectory(item, position)
        }
    }

    fun onItemLongClicked(item: FileItem) {
        toggleSelection(item)
    }

    fun onRefresh() {
        if (current.value.currentPath.isEmpty()) return
        reloadCurrent(silent = true)
    }

    fun onContentChanged(vararg paths: String?) {
        if (!initialized) return
        val currentPath = current.value.currentPath
        var reload = false
        for (rawPath in paths) {
            if (rawPath == null) continue
            val normalized = RemoteFolderPickerLogic.normalizePath(remoteName, rawPath)
            if (directory.isPathInCache(normalized)) {
                directory.removePathFromCache(normalized)
            }
            if (normalized == currentPath) reload = true
        }
        if (reload) reloadCurrent(silent = true)
    }

    fun onBreadcrumbClicked(path: String?) {
        if (path == null) return
        val snapshot = current.value
        val target = RemoteFolderPickerLogic.canonicalPath(remoteName, path)
        if (target == snapshot.currentPath) return
        navigateTo(
            target = target,
            pathStack = RemoteFolderPickerLogic.buildPathStack(remoteName, target),
            requestScroll = directoryPositions[target],
        )
    }

    fun toggleSearch() = display.toggleSearch()

    fun searchDirContent(search: String) = display.searchDirContent(search)

    fun sortBySelection(
        sortById: Int,
        sortOrderId: Int,
    ) = display.sortBySelection(sortById, sortOrderId)

    fun requestNewFolder() {
        effectsChannel.trySend(RemoteFolderPickerEffect.ShowNewFolderDialog)
    }

    fun createFolder(input: String) {
        val snapshot = current.value
        if (snapshot.creatingFolder) return
        val newPath =
            RemoteFolderPickerLogic.newFolderPath(remoteName, snapshot.currentPath, input)
                ?: return
        current.value = snapshot.copy(creatingFolder = true)
        effectsChannel.trySend(
            RemoteFolderPickerEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
            ),
        )
    }

    fun onMakeDirectoryFinished(
        pathWhenStarted: String,
        success: Boolean,
    ) {
        val snapshot = current.value
        if (snapshot.creatingFolder) {
            current.value = snapshot.copy(creatingFolder = false)
        }
        effectsChannel.trySend(
            if (success) {
                RemoteFolderPickerEffect.FolderCreated
            } else {
                RemoteFolderPickerEffect.FolderCreationFailed
            },
        )
        if (pathWhenStarted != snapshot.currentPath) {
            directory.removePathFromCache(pathWhenStarted)
            return
        }
        display.cancelPendingWork()
        val reloading = current.value
        current.value = reloading.copy(loading = true, directoryError = false)
        effectsChannel.trySend(RemoteFolderPickerEffect.CancelListing)
        effectsChannel.trySend(
            RemoteFolderPickerEffect.LoadDirectory(
                remoteName = remoteName,
                path = reloading.currentPath,
                startAtRoot = reloading.startAtRoot,
                silent = false,
            ),
        )
    }

    fun onMakeDirectoryCancelled(pathWhenStarted: String) {
        val snapshot = current.value
        if (!snapshot.creatingFolder) return
        current.value = snapshot.copy(creatingFolder = false)
        directory.removePathFromCache(pathWhenStarted)
        if (pathWhenStarted == snapshot.currentPath) {
            needsRefresh = true
        }
    }

    fun confirm() {
        val snapshot = current.value
        if (snapshot.directoryError) return
        effectsChannel.trySend(
            RemoteFolderPickerEffect.DirectorySelected(
                RemoteFolderPickerLogic.resultPath(
                    remoteName,
                    snapshot.currentPath,
                    snapshot.startAtRoot,
                ),
            ),
        )
    }

    fun goToRoot(isSetAsDefault: Boolean) {
        goTo(root = true, isSetAsDefault = isSetAsDefault)
    }

    fun goToHome(isSetAsDefault: Boolean) {
        goTo(root = false, isSetAsDefault = isSetAsDefault)
    }

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
    ) {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        val normalizedPath = RemoteFolderPickerLogic.canonicalPath(remoteName, path)
        if (normalizedPath != snapshot.currentPath) return
        when {
            items == null && silent -> {
                if (snapshot.items.isEmpty() &&
                    directory.directoryContent.isEmpty() &&
                    !snapshot.directoryError
                ) {
                    handleDirectoryError(snapshot)
                } else {
                    current.value = snapshot.copy(loading = false)
                }
            }

            items == null -> {
                handleDirectoryError(snapshot)
            }

            else -> {
                applyDirectoryLoaded(snapshot, items, silent)
            }
        }
    }

    private fun handleDirectoryError(snapshot: UiState) {
        display.cancelPendingWork()
        pendingSelection = null
        directory.removePathFromCache(snapshot.currentPath)
        directory.setPath(snapshot.currentPath)
        current.value =
            snapshot.copy(
                items = emptyList(),
                initialized = true,
                loading = false,
                directoryError = true,
                selectedItems = emptyList(),
            )
        effectsChannel.trySend(RemoteFolderPickerEffect.ShowDirectoryError)
    }

    private fun applyDirectoryLoaded(
        snapshot: UiState,
        items: List<FileItem>,
        silent: Boolean,
    ) {
        val path = snapshot.currentPath
        display.prepareLoadedDirectory(
            path = path,
            items = items,
            sortOrder = snapshot.sortOrder,
        ) commit@{ prepared ->
            val latest = current.value
            if (latest.currentPath != path) return@commit
            directory.set(path, prepared.sorted)
            val pending = pendingSelection
            val selectedItems =
                when {
                    pending != null -> {
                        pendingSelection = null
                        pending.filter { it in prepared.visible }
                    }

                    silent -> {
                        latest.selectedItems.filter { it in prepared.visible }
                    }

                    else -> {
                        emptyList()
                    }
                }
            current.value =
                latest.copy(
                    items = prepared.visible,
                    initialized = true,
                    loading = false,
                    directoryError = false,
                    sortOrder = prepared.sortOrder,
                    selectedItems = selectedItems,
                )
        }
    }

    fun snapshotForSave(): RemoteFolderPickerSnapshot {
        val snapshot = current.value
        return RemoteFolderPickerSnapshot(
            path = snapshot.currentPath,
            items = directory.directoryContent.toList(),
            searchMode = snapshot.searchMode,
            searchString = snapshot.searchString,
            selectedItems = snapshot.selectedItems,
            startAtRoot = snapshot.startAtRoot,
        )
    }

    private fun openDirectory(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = current.value
        val target = RemoteFolderPickerLogic.canonicalPath(remoteName, item.path)
        if (target == snapshot.currentPath) return
        directoryPositions[snapshot.currentPath] = position
        navigateTo(
            target = target,
            pathStack = snapshot.pathStack + snapshot.currentPath,
            requestScroll = null,
        )
    }

    private fun navigateTo(
        target: String,
        pathStack: List<String>,
        requestScroll: Int?,
    ) {
        display.cancelPendingWork()
        val snapshot = current.value
        val base =
            snapshot.copy(
                currentPath = target,
                pathStack = pathStack,
                breadcrumbs =
                    RemoteFolderPickerLogic.breadcrumbs(
                        remoteName,
                        remoteDisplayName,
                        target,
                    ),
                searchMode = false,
                searchString = null,
                selectedItems = emptyList(),
                scrollPosition = requestScroll ?: snapshot.scrollPosition,
                scrollToken =
                    if (requestScroll != null) {
                        snapshot.scrollToken + 1
                    } else {
                        snapshot.scrollToken
                    },
            )
        effectsChannel.trySend(RemoteFolderPickerEffect.CancelListing)
        if (directory.isPathInCache(target)) {
            showCachedDirectory(target, base, directory.isContentValid(target))
        } else {
            loadUncachedDirectory(target, base)
        }
    }

    private fun showCachedDirectory(
        target: String,
        base: UiState,
        valid: Boolean,
    ) {
        directory.restoreFromCache(target)
        val source = directory.directoryContent.toList()
        current.value =
            base.copy(
                items = emptyList(),
                initialized = false,
                loading = !valid,
                directoryError = false,
                sortOrder = base.sortOrder,
            )
        if (!valid) {
            effectsChannel.trySend(
                RemoteFolderPickerEffect.LoadDirectory(
                    remoteName = remoteName,
                    path = target,
                    startAtRoot = base.startAtRoot,
                    silent = true,
                ),
            )
        }
        display.prepareLoadedDirectory(
            path = target,
            items = source,
            sortOrder = base.sortOrder,
        ) commit@{ prepared ->
            val latest = current.value
            if (latest.currentPath != target) return@commit
            directory.set(target, prepared.sorted)
            current.value =
                latest.copy(
                    items = prepared.visible,
                    initialized = true,
                    loading = !valid,
                    directoryError = false,
                    sortOrder = prepared.sortOrder,
                )
        }
    }

    private fun loadUncachedDirectory(
        target: String,
        base: UiState,
    ) {
        directory.setPath(target)
        current.value =
            base.copy(
                items = emptyList(),
                initialized = false,
                loading = true,
                directoryError = false,
            )
        effectsChannel.trySend(
            RemoteFolderPickerEffect.LoadDirectory(
                remoteName = remoteName,
                path = target,
                startAtRoot = base.startAtRoot,
                silent = false,
            ),
        )
    }

    private fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    ) {
        display.cancelPendingWork()
        val snapshot = current.value
        val rootPath = RemoteFolderPickerLogic.rootPath(remoteName)
        directory.clear()
        directory.setPath(rootPath)
        current.value =
            snapshot.copy(
                currentPath = rootPath,
                pathStack = emptyList(),
                breadcrumbs =
                    RemoteFolderPickerLogic.breadcrumbs(
                        remoteName,
                        remoteDisplayName,
                        rootPath,
                    ),
                items = emptyList(),
                initialized = false,
                loading = true,
                directoryError = false,
                searchMode = false,
                searchString = null,
                selectedItems = emptyList(),
                startAtRoot = root,
                scrollPosition = null,
            )
        effectsChannel.trySend(RemoteFolderPickerEffect.CancelListing)
        effectsChannel.trySend(
            RemoteFolderPickerEffect.LoadDirectory(
                remoteName = remoteName,
                path = rootPath,
                startAtRoot = root,
                silent = false,
            ),
        )
        effectsChannel.trySend(
            RemoteFolderPickerEffect.SaveGoToPreference(
                startAtRoot = root,
                isSetAsDefault = isSetAsDefault,
            ),
        )
    }

    private fun reloadCurrent(silent: Boolean) {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        display.cancelPendingWork()
        val retryingError = snapshot.directoryError
        current.value = snapshot.copy(loading = true, directoryError = false)
        effectsChannel.trySend(RemoteFolderPickerEffect.CancelListing)
        effectsChannel.trySend(
            RemoteFolderPickerEffect.LoadDirectory(
                remoteName = remoteName,
                path = snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
                silent = silent && !retryingError,
            ),
        )
    }

    fun setDirectory(items: List<FileItem>) = display.setDirectory(items, initialized = true)

    fun clearDirectory() = display.setDirectory(emptyList(), initialized = false)

    fun updateDirectory(items: List<FileItem>) = display.updateDirectory(items)

    fun setSortedItems(items: List<FileItem>) = display.setSortedItems(items)

    fun setSearchMode(searchMode: Boolean) = display.setSearchMode(searchMode)

    fun setDisplaySettings(
        wrapFileNames: Boolean,
        thumbnailsVisible: Boolean,
        thumbnailSizeLimit: Long,
    ) = display.setDisplaySettings(wrapFileNames, thumbnailsVisible, thumbnailSizeLimit)

    fun toggleSelection(item: FileItem) =
        display.updateSelection { selected ->
            selected.toMutableList().apply {
                if (!remove(item)) add(item)
            }
        }

    fun setSelection(items: List<FileItem>) = display.updateSelection { items.toList() }

    fun requestScroll(position: Int) = display.requestScroll(position)

    companion object {
        const val DEFAULT_SEARCH_DEBOUNCE_MILLIS = 180L
    }
}
