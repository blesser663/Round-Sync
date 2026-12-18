@file:Suppress(
    "TooManyFunctions",
    "LargeClass",
    "CyclomaticComplexMethod",
    "LongMethod",
    "LongParameterList",
    "ReturnCount",
)

package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.DirectoryListingError
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns explorer navigation, cache, search/selection/move state and background
 * sorting/filtering. The fragment keeps the single DirectoryViewModel listing
 * boundary and performs platform side effects in response to [ExplorerEffect]s.
 */
internal class ExplorerViewModel(
    private val sortDispatcher: CoroutineDispatcher = Dispatchers.Default,
    now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val directory = DirectoryObject(now)
    private val directoryPositions = mutableMapOf<String, Int>()
    private val current = MutableStateFlow(ExplorerUiState())
    val state = current.asStateFlow()

    private data class PendingLoad(
        val effect: ExplorerEffect.LoadDirectory,
        val id: Long,
        var delivered: Boolean = false,
    )

    private data class PendingMutation(
        val effect: ExplorerEffect,
        val mutation: ExplorerMutation,
        val pathWhenStarted: String,
        val id: Long,
    )

    private data class PendingListing(
        val path: String,
        val items: List<FileItem>,
        val silent: Boolean,
    )

    private val effectsChannel = Channel<ExplorerEffect>(Channel.BUFFERED)
    val effects: Flow<ExplorerEffect> =
        effectsChannel
            .receiveAsFlow()
            .filter(::isCurrentEffectRequest)
            .onEach(::markEffectDelivered)

    private var initialized = false
    private var lastHandledListing: DirectoryViewModel.Listing? = null
    private var replayPendingEffect = false
    private var pendingLoad: PendingLoad? = null
    private var activeMutation: PendingMutation? = null
    private val mutationQueue = ArrayDeque<PendingMutation>()
    private var pendingListing: PendingListing? = null
    private var pendingErrorPath: String? = null
    private var awaitingListingPath: String? = null
    private var nextRequestId = 1L
    private var directoryRevision = 0L
    private var deferredRestoredSelection: List<FileItem>? = null

    private var navigationJob: Job? = null
    private var navigationGeneration = 0L
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var sortJob: Job? = null
    private var sortGeneration = 0L

    /** Returns false when the same completed listing is replayed after view recreation. */
    fun claimListing(listing: DirectoryViewModel.Listing): Boolean {
        if (listing === lastHandledListing) return false
        lastHandledListing = listing
        val load = pendingLoad
        if (load != null &&
            load.effect.remoteName == listing.remote &&
            load.effect.path == listing.path
        ) {
            pendingLoad = null
        }
        return true
    }

    fun initialize(start: ExplorerStartState) {
        if (initialized) return
        initialized = true
        val restored = start.restored
        val root = ExplorerLogic.rootPath(start.remoteName)
        val path = restored?.path?.takeIf { it.isNotEmpty() } ?: root
        val startAtRoot = restored?.startAtRoot ?: start.startAtRoot
        val searchMode = restored?.searchMode == true
        val searchString = if (searchMode) restored?.searchString else null
        val moveMode = restored?.moveMode == true
        val restoredSelected = restored?.selectedItems.orEmpty()
        val restoredContent = restored?.items

        directory.clear()
        directoryRevision++
        val restoredSearchPending =
            restored != null &&
                restoredContent != null &&
                restoredContent.isNotEmpty() &&
                searchMode &&
                !searchString.isNullOrEmpty()
        if (restoredSearchPending && !moveMode) {
            deferredRestoredSelection = restoredSelected.toList()
        }
        var items: List<FileItem> = emptyList()
        var initializedContent = false
        var loading = false
        var shouldLoad = false
        when {
            restored != null && restoredContent != null -> {
                directory.set(path, restoredContent)
                directoryRevision++
                if (restoredContent.isEmpty()) {
                    loading = start.loadDirectory
                    shouldLoad = start.loadDirectory
                } else if (!restoredSearchPending) {
                    items = restoredContent.toList()
                    initializedContent = true
                }
            }

            restored != null -> {
                // Saved content was trimmed: clear the cache and reload the saved path.
                directory.clear()
                directory.setPath(path)
                directoryRevision++
                loading = start.loadDirectory
                shouldLoad = start.loadDirectory
            }

            else -> {
                directory.setPath(path)
                directoryRevision++
                loading = start.loadDirectory
                shouldLoad = start.loadDirectory
            }
        }

        val breadcrumbs =
            ExplorerLogic.breadcrumbs(start.remoteName, start.remoteDisplayName, path)
        current.value =
            ExplorerUiState(
                remoteName = start.remoteName,
                remoteDisplayName = start.remoteDisplayName,
                currentPath = path,
                pathStack =
                    if (restored != null) {
                        ExplorerLogic.buildPathStack(start.remoteName, path)
                    } else {
                        emptyList()
                    },
                breadcrumbs = breadcrumbs,
                items = items,
                initialized = initializedContent,
                loading = loading,
                sortOrder = start.sortOrder,
                searchMode = searchMode,
                searchString = searchString,
                selectedItems =
                    if (moveMode || restoredSearchPending) emptyList() else restoredSelected,
                moveMode = moveMode,
                moveItems = if (moveMode) restoredSelected else emptyList(),
                moveStartPath = restored?.moveStartPath,
                renameItem = restored?.renameItem,
                downloadList = restored?.downloadList.orEmpty(),
                syncRemotePath = restored?.syncRemotePath,
                syncTarget =
                    restored
                        ?.syncTarget
                        ?.takeIf { it.isValid() && it.remoteName == start.remoteName },
                syncDirection = if (restored != null) restored.syncDirection else 0,
                startAtRoot = startAtRoot,
                wrapFileNames = start.wrapFileNames,
                thumbnailsVisible = start.thumbnailsVisible,
                thumbnailSizeLimit = start.thumbnailSizeLimit,
            )
        if (shouldLoad) {
            emitLoad(
                remoteName = start.remoteName,
                path = path,
                startAtRoot = startAtRoot,
                silent = false,
            )
        }
        if (searchMode) {
            val restoredQuery = searchString.orEmpty()
            effectsChannel.trySend(ExplorerEffect.SetSearchQuery(restoredQuery))
            effectsChannel.trySend(ExplorerEffect.ShowSearch)
            val pendingContent = if (restoredSearchPending) restoredContent?.toList().orEmpty() else emptyList()
            if (pendingContent.isNotEmpty()) {
                scheduleRestoredSearch(
                    path = path,
                    content = pendingContent,
                    query = restoredQuery,
                )
            }
        }
    }

    fun onStart() {
        if (!initialized) return
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        val awaitingWork =
            pendingLoad != null ||
                pendingListing != null ||
                pendingErrorPath == snapshot.currentPath
        if (snapshot.loading && awaitingWork) return
        if (directory.isContentValid(snapshot.currentPath)) return
        cancelAllContentJobs()
        current.value = snapshot.copy(loading = true, directoryError = null)
        effectsChannel.trySend(ExplorerEffect.CancelListing)
        emitLoad(
            remoteName = snapshot.remoteName,
            path = snapshot.currentPath,
            startAtRoot = snapshot.startAtRoot,
            silent = true,
        )
    }

    /**
     * Runs a consumed mutation request in the ViewModel scope so it survives view
     * recreation and finishes exactly once. The view only observes the result.
     */
    internal fun launchMutationWork(block: suspend () -> Unit): Job = viewModelScope.launch { block() }

    /** Marks in-flight view-bound work for replay after the view is recreated. */
    fun onViewDestroyed() {
        replayPendingEffect = true
    }

    /**
     * Re-emits only the unfinished listing request after view recreation. Mutations
     * are consumed exactly once by the view and must never be replayed, because their
     * runner owns the remote side effect across configuration changes.
     */
    fun onViewAvailable() {
        if (!replayPendingEffect) return
        replayPendingEffect = false
        val snapshot = current.value
        val load = pendingLoad
        if (load != null) {
            val matchesCurrentPath =
                load.effect.remoteName == snapshot.remoteName &&
                    load.effect.path == snapshot.currentPath
            if (load.delivered && snapshot.loading && matchesCurrentPath) {
                load.delivered = false
                effectsChannel.trySend(load.effect)
            }
        }
    }

    private fun isCurrentEffectRequest(effect: ExplorerEffect): Boolean =
        when (effect) {
            is ExplorerEffect.LoadDirectory -> {
                pendingLoad?.id == effect.requestId
            }

            is ExplorerEffect.MakeDirectory -> {
                activeMutation?.id == effect.requestId
            }

            is ExplorerEffect.RenameFile -> {
                activeMutation?.id == effect.requestId
            }

            else -> {
                true
            }
        }

    private fun markEffectDelivered(effect: ExplorerEffect) {
        if (effect is ExplorerEffect.LoadDirectory) {
            pendingLoad?.takeIf { it.id == effect.requestId }?.delivered = true
        }
    }

    fun onEvent(event: ExplorerEvent) {
        when (event) {
            is ExplorerEvent.ItemClicked -> {
                onItemClicked(event.item, event.position)
            }

            is ExplorerEvent.ItemLongClicked -> {
                toggleSelection(event.item)
            }

            is ExplorerEvent.ItemIconClicked -> {
                toggleSelection(event.item)
            }

            is ExplorerEvent.ItemOptionsClicked -> {
                effectsChannel.trySend(ExplorerEffect.ShowFileMenu(event.item))
            }

            ExplorerEvent.BackgroundClicked -> {
                onBackgroundClicked()
            }

            is ExplorerEvent.BreadcrumbClicked -> {
                onBreadcrumbClicked(event.path)
            }

            is ExplorerEvent.SearchQueryChanged -> {
                onSearchQueryChanged(event.query)
            }

            is ExplorerEvent.SearchToggled -> {
                toggleSearch(event.queryEmpty)
            }

            is ExplorerEvent.SearchClearClicked -> {
                onSearchClearClicked(event.queryEmpty)
            }

            is ExplorerEvent.SortSelected -> {
                sortSelected(event.sortById, event.sortOrderId)
            }

            ExplorerEvent.SelectAll -> {
                selectAll()
            }

            ExplorerEvent.CancelSelection -> {
                clearSelection()
            }

            ExplorerEvent.MoveSelected -> {
                startMove(current.value.selectedItems.toList())
            }

            ExplorerEvent.DownloadSelected -> {
                requestDownload(current.value.selectedItems.toList())
            }

            ExplorerEvent.RenameSelected -> {
                current.value.selectedItems
                    .firstOrNull()
                    ?.let(::requestRename)
            }

            ExplorerEvent.DeleteSelected -> {
                requestDelete(current.value.selectedItems.toList())
            }

            is ExplorerEvent.MoveRequested -> {
                startMove(event.items)
            }

            ExplorerEvent.CancelMove -> {
                cancelMove()
            }

            ExplorerEvent.ConfirmMove -> {
                confirmMove()
            }

            ExplorerEvent.Refresh -> {
                reloadCurrent(silent = true)
            }

            is ExplorerEvent.ContentChanged -> {
                onContentChanged(event.remoteName, event.paths)
            }

            is ExplorerEvent.CreateFolderSubmitted -> {
                createFolder(event.input)
            }

            is ExplorerEvent.RenameRequested -> {
                requestRename(event.item)
            }

            is ExplorerEvent.RenameSubmitted -> {
                submitRename(event.input)
            }

            is ExplorerEvent.DeleteRequested -> {
                requestDelete(event.items)
            }

            is ExplorerEvent.DeleteConfirmed -> {
                confirmDelete(event.items)
            }

            is ExplorerEvent.DownloadRequested -> {
                requestDownload(event.items)
            }

            ExplorerEvent.DownloadCancelled -> {
                clearDownloadList()
            }

            is ExplorerEvent.DownloadDestinationSelected -> {
                completeDownload(event.selectedPath)
            }

            ExplorerEvent.UploadRequested -> {
                effectsChannel.trySend(ExplorerEffect.LaunchUploadPicker)
            }

            is ExplorerEvent.UploadFilesSelected -> {
                queueUploads(event.paths)
            }

            is ExplorerEvent.SyncRequested -> {
                requestSync(event.path)
            }

            is ExplorerEvent.SyncDirectionSelected -> {
                selectSyncDirection(event.direction)
            }

            is ExplorerEvent.SyncDestinationSelected -> {
                completeSync(event.localPath)
            }

            is ExplorerEvent.GoToRoot -> {
                goTo(root = true, isSetAsDefault = event.isSetAsDefault)
            }

            is ExplorerEvent.GoToHome -> {
                goTo(root = false, isSetAsDefault = event.isSetAsDefault)
            }

            is ExplorerEvent.DirectoryLoaded -> {
                onDirectoryLoaded(event.path, event.items, event.silent)
            }

            is ExplorerEvent.MutationFinished -> {
                onMutationFinished(event)
            }

            is ExplorerEvent.EmptyTrashFinished -> {
                effectsChannel.trySend(
                    ExplorerEffect.ShowToast(
                        if (event.success) {
                            ExplorerToast.TRASH_EMPTIED
                        } else {
                            ExplorerToast.TRASH_EMPTY_FAILED
                        },
                    ),
                )
            }

            is ExplorerEvent.LinkFinished -> {
                effectsChannel.trySend(ExplorerEffect.ShowLinkResult(event.link))
            }

            is ExplorerEvent.SetDisplaySettings -> {
                setDisplaySettings(event)
            }

            ExplorerEvent.NewFolderDialogRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowNewFolderDialog)
            }

            ExplorerEvent.SortDialogRequested -> {
                effectsChannel.trySend(
                    ExplorerEffect.ShowSortDialog(current.value.sortOrder),
                )
            }

            ExplorerEvent.ServeDialogRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowServeDialog)
            }

            ExplorerEvent.GoToDialogRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowGoToDialog)
            }

            ExplorerEvent.EmptyTrashRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowEmptyTrashDialog)
            }

            ExplorerEvent.EmptyTrashConfirmed -> {
                effectsChannel.trySend(ExplorerEffect.EmptyTrash)
            }

            is ExplorerEvent.LinkRequested -> {
                effectsChannel.trySend(
                    ExplorerEffect.GenerateLink(event.path, current.value.startAtRoot),
                )
            }

            is ExplorerEvent.PropertiesRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowFileProperties(event.item))
            }

            is ExplorerEvent.OpenAsDialogRequested -> {
                effectsChannel.trySend(ExplorerEffect.ShowOpenAsDialog(event.item))
            }

            is ExplorerEvent.OpenAsOptionSelected -> {
                effectsChannel.trySend(ExplorerEffect.OpenFile(event.item, event.mode))
            }

            is ExplorerEvent.FileServeRequested -> {
                effectsChannel.trySend(
                    ExplorerEffect.ShowFileServeDialog(event.item, current.value.startAtRoot),
                )
            }
        }
    }

    fun onBackPressed(
        fabOpen: Boolean = false,
        searchQueryEmpty: Boolean = true,
    ): Boolean {
        val snapshot = current.value
        if (snapshot.moveMode) {
            cancelMove()
            return true
        }
        if (snapshot.selectedItems.isNotEmpty()) {
            noteSelectionInteraction()
            current.value = snapshot.copy(selectedItems = emptyList())
            return true
        }
        if (snapshot.searchMode) {
            toggleSearch(searchQueryEmpty)
            return true
        }
        if (fabOpen) {
            effectsChannel.trySend(ExplorerEffect.CloseFab)
            return true
        }
        if (snapshot.pathStack.isEmpty()) return false
        val target = snapshot.pathStack.last()
        val stack = snapshot.pathStack.dropLast(1)
        val breadcrumbs = ExplorerLogic.removeLastBreadcrumb(snapshot.breadcrumbs)
        navigateTo(
            target = target,
            stack = stack,
            breadcrumbs = breadcrumbs,
            restoreScroll = true,
            exitSearch = false,
            cancelListingCount = 2,
            uncachedSilent = false,
        )
        return true
    }

    fun snapshotForSave(): ExplorerSnapshot {
        val snapshot = current.value
        val awaitingCommit =
            pendingListing?.path == snapshot.currentPath ||
                pendingErrorPath == snapshot.currentPath
        val items =
            if (awaitingCommit) {
                // Saved content must not resurrect stale entries while a new listing is sorting.
                emptyList()
            } else {
                directory.directoryContent.toList()
            }
        return ExplorerSnapshot(
            path = snapshot.currentPath,
            items = items,
            searchMode = snapshot.searchMode,
            searchString = snapshot.searchString,
            renameItem = snapshot.renameItem,
            selectedItems =
                if (awaitingCommit) {
                    emptyList()
                } else {
                    deferredRestoredSelection ?: snapshot.selectedItems
                },
            moveMode = snapshot.moveMode,
            moveItems = snapshot.moveItems,
            startAtRoot = snapshot.startAtRoot,
            downloadList = snapshot.downloadList,
            moveStartPath = snapshot.moveStartPath,
            syncDirection = snapshot.syncDirection,
            syncRemotePath = snapshot.syncRemotePath,
            syncTarget = snapshot.syncTarget,
        )
    }

    private fun onItemClicked(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = current.value
        when {
            snapshot.selectedItems.isNotEmpty() -> toggleSelection(item)
            snapshot.moveMode -> if (item.isDir) openDirectory(item, position)
            item.isDir -> openDirectory(item, position)
            else -> effectsChannel.trySend(ExplorerEffect.OpenFile(item))
        }
    }

    private fun onBackgroundClicked() {
        val snapshot = current.value
        when {
            snapshot.selectedItems.isNotEmpty() -> {
                noteSelectionInteraction()
                current.value = snapshot.copy(selectedItems = emptyList())
            }

            snapshot.moveMode -> {
                cancelMove()
            }
        }
    }

    private fun toggleSelection(item: FileItem) {
        val snapshot = current.value
        if (snapshot.moveMode) return
        noteSelectionInteraction()
        val selected = snapshot.selectedItems.toMutableList()
        if (!selected.remove(item)) {
            selected.add(item)
        }
        current.value = snapshot.copy(selectedItems = selected)
    }

    private fun clearSelection() {
        noteSelectionInteraction()
        val snapshot = current.value
        if (snapshot.selectedItems.isEmpty()) return
        current.value = snapshot.copy(selectedItems = emptyList())
    }

    private fun selectAll() {
        val snapshot = current.value
        if (snapshot.moveMode) return
        noteSelectionInteraction()
        val selected =
            if (snapshot.selectedItems.size == snapshot.items.size) {
                emptyList()
            } else {
                snapshot.items.toList()
            }
        current.value = snapshot.copy(selectedItems = selected)
    }

    private fun openDirectory(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = current.value
        directoryPositions[snapshot.currentPath] = position
        val stack = snapshot.pathStack + snapshot.currentPath
        val breadcrumbs = snapshot.breadcrumbs + ExplorerBreadcrumb(item.name, item.path)
        navigateTo(
            target = item.path,
            stack = stack,
            breadcrumbs = breadcrumbs,
            restoreScroll = false,
            exitSearch = true,
            cancelListingCount = 1,
            uncachedSilent = false,
        )
    }

    private fun onBreadcrumbClicked(path: String) {
        effectsChannel.trySend(ExplorerEffect.CloseFab)
        var snapshot = current.value
        if (snapshot.searchMode) {
            val queryEmpty = snapshot.searchString.isNullOrEmpty()
            snapshot = exitSearchState(snapshot)
            current.value = snapshot
            emitExitSearchEffects(queryEmpty)
            if (snapshot.currentPath == path) return
        } else if (snapshot.currentPath == path) {
            return
        }
        val stack = ExplorerLogic.pathStackAfterBreadcrumb(snapshot.pathStack, path)
        val breadcrumbs = ExplorerLogic.removeBreadcrumbsUpTo(snapshot.breadcrumbs, path)
        navigateTo(
            target = path,
            stack = stack,
            breadcrumbs = breadcrumbs,
            restoreScroll = true,
            exitSearch = false,
            cancelListingCount = 1,
            uncachedSilent = false,
        )
    }

    private fun navigateTo(
        target: String,
        stack: List<String>,
        breadcrumbs: List<ExplorerBreadcrumb>,
        restoreScroll: Boolean,
        exitSearch: Boolean,
        cancelListingCount: Int,
        uncachedSilent: Boolean,
    ) {
        val snapshot = current.value
        deferredRestoredSelection = null
        if (exitSearch && snapshot.searchMode) {
            emitExitSearchEffects(snapshot.searchString.isNullOrEmpty())
        }
        cancelAllContentJobs()
        pendingLoad = null
        awaitingListingPath = null
        repeat(cancelListingCount) {
            effectsChannel.trySend(ExplorerEffect.CancelListing)
        }
        effectsChannel.trySend(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
        var base =
            snapshot.copy(
                currentPath = target,
                pathStack = stack,
                breadcrumbs = breadcrumbs,
                selectedItems = emptyList(),
                directoryError = null,
            )
        if (exitSearch && snapshot.searchMode) {
            base = base.copy(searchMode = false, searchString = "")
        }
        if (restoreScroll) {
            val position = directoryPositions[target]
            if (position != null) {
                base =
                    base.copy(
                        scrollPosition = position,
                        scrollOffset = 10,
                        scrollToken = base.scrollToken + 1,
                    )
            }
        }
        if (directory.isPathInCache(target)) {
            val valid = directory.isContentValid(target)
            directory.restoreFromCache(target)
            directoryRevision++
            val cached = directory.directoryContent.toList()
            current.value =
                base.copy(
                    items = cached,
                    initialized = true,
                    loading = !valid,
                )
            scheduleCachedSort(
                path = target,
                cached = cached,
                sortOrder = base.sortOrder,
                loadingWhenFinished = !valid,
            )
            if (!valid) {
                emitLoad(
                    remoteName = base.remoteName,
                    path = target,
                    startAtRoot = base.startAtRoot,
                    silent = true,
                )
            }
        } else {
            directory.setPath(target)
            directoryRevision++
            current.value =
                base.copy(
                    items = emptyList(),
                    initialized = false,
                    loading = true,
                )
            emitLoad(
                remoteName = base.remoteName,
                path = target,
                startAtRoot = base.startAtRoot,
                silent = uncachedSilent,
            )
        }
    }

    private fun scheduleCachedSort(
        path: String,
        cached: List<FileItem>,
        sortOrder: Int,
        loadingWhenFinished: Boolean,
    ) {
        val generation = navigationGeneration
        navigationJob =
            viewModelScope.launch {
                val prepared =
                    withContext(sortDispatcher) {
                        ExplorerLogic.prepareDirectory(
                            cached,
                            sortOrder,
                            false,
                            null,
                        )
                    }
                if (generation != navigationGeneration) return@launch
                if (current.value.currentPath != path) return@launch
                directory.setContent(prepared.sorted)
                directoryRevision++
                val resolved =
                    filterForLatestSearch(
                        fullSorted = prepared.sorted,
                        path = path,
                        isCurrent = { generation == navigationGeneration },
                    ) ?: return@launch
                val latest = resolved.first
                val visible = resolved.second
                val searchActive = latest.searchMode && latest.searchString != null
                val selected =
                    if (searchActive && latest.items != visible) {
                        emptyList()
                    } else {
                        latest.selectedItems
                    }
                current.value =
                    latest.copy(
                        items = visible,
                        selectedItems = selected,
                        initialized = true,
                        sortOrder = prepared.sortOrder,
                        loading = if (latest.loading) loadingWhenFinished else latest.loading,
                        directoryError = null,
                    )
            }
    }

    private fun onSearchQueryChanged(query: String) {
        deferredRestoredSelection = null
        val snapshot = current.value
        current.value = snapshot.copy(searchString = query)
        scheduleSearch(
            query = query,
            expectedQuery = query,
        )
    }

    private fun onSearchClearClicked(queryEmpty: Boolean) {
        if (queryEmpty) {
            toggleSearch(queryEmpty = true)
            return
        }
        onSearchQueryChanged("")
        effectsChannel.trySend(ExplorerEffect.SetSearchQuery(""))
        effectsChannel.trySend(ExplorerEffect.HideSearchKeyboard)
    }

    private fun scheduleSearch(
        query: String,
        expectedQuery: String,
    ) {
        cancelSearchJob()
        val snapshot = current.value
        val path = snapshot.currentPath
        val generation = searchGeneration
        searchJob =
            viewModelScope.launch {
                var source = directory.directoryContent.toList()
                var shown = current.value.items
                while (true) {
                    val revision = directoryRevision
                    val next =
                        withContext(sortDispatcher) {
                            ExplorerLogic.nextSearchContent(source, shown, query)
                        }
                    if (generation != searchGeneration) return@launch
                    val latest = current.value
                    if (latest.currentPath != path) return@launch
                    if (latest.searchString != expectedQuery) return@launch
                    if (directoryRevision != revision) {
                        source = directory.directoryContent.toList()
                        shown = latest.items
                        continue
                    }
                    if (next != null) {
                        current.value =
                            latest.copy(
                                items = next,
                                initialized = latest.initialized || source.isNotEmpty(),
                                selectedItems = emptyList(),
                            )
                    } else if (!latest.initialized && source.isNotEmpty()) {
                        current.value = latest.copy(initialized = true)
                    }
                    return@launch
                }
            }
    }

    private fun scheduleRestoredSearch(
        path: String,
        content: List<FileItem>,
        query: String,
    ) {
        cancelSearchJob()
        val generation = searchGeneration
        searchJob =
            viewModelScope.launch {
                val visible =
                    withContext(sortDispatcher) {
                        ExplorerLogic.filterForSearch(content, query)
                    }
                if (generation != searchGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != path) return@launch
                if (!latest.searchMode || latest.searchString != query) return@launch
                val selected =
                    consumeDeferredSelection(visible)
                        ?: filterSelectionByIdentity(latest.selectedItems, visible)
                current.value =
                    latest.copy(
                        items = visible,
                        initialized = true,
                        selectedItems = selected,
                    )
            }
    }

    private fun resumeRestoredSearchAfterSilentFailure(snapshot: ExplorerUiState) {
        val query = snapshot.searchString
        if (snapshot.initialized || !snapshot.searchMode || query.isNullOrEmpty()) return
        val content = directory.directoryContent.toList()
        if (content.isEmpty()) return
        scheduleRestoredSearch(
            path = snapshot.currentPath,
            content = content,
            query = query,
        )
    }

    private fun exitSearchState(snapshot: ExplorerUiState): ExplorerUiState {
        cancelSearchJob()
        deferredRestoredSelection = null
        val content = directory.directoryContent.toList()
        val changed = snapshot.items != content
        return snapshot.copy(
            searchMode = false,
            searchString = "",
            items = content,
            initialized = snapshot.initialized || content.isNotEmpty(),
            selectedItems = if (changed) emptyList() else snapshot.selectedItems,
        )
    }

    private fun toggleSearch(queryEmpty: Boolean) {
        val snapshot = current.value
        if (snapshot.searchMode) {
            val exited = exitSearchState(snapshot)
            current.value = exited
            effectsChannel.trySend(ExplorerEffect.HideSearch)
            if (!queryEmpty) {
                effectsChannel.trySend(ExplorerEffect.SetSearchQuery(""))
            }
        } else {
            current.value = snapshot.copy(searchMode = true)
            effectsChannel.trySend(ExplorerEffect.ShowSearch)
        }
    }

    private fun emitExitSearchEffects(queryEmpty: Boolean) {
        effectsChannel.trySend(ExplorerEffect.HideSearch)
        if (!queryEmpty) {
            effectsChannel.trySend(ExplorerEffect.SetSearchQuery(""))
        }
    }

    private fun sortSelected(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val initial = current.value
        val pending = pendingListing?.takeIf { it.path == initial.currentPath }
        val pendingError = pendingErrorPath == initial.currentPath
        val source = pending?.items ?: directory.directoryContent.toList()
        if (!pendingError && source.isEmpty()) return
        val targetSortOrder = ExplorerLogic.sortTokenForSelection(sortById, sortOrderId)
        cancelAllContentJobs()
        if (pendingError) {
            current.value = current.value.copy(sortOrder = targetSortOrder)
            if (targetSortOrder > 0) {
                effectsChannel.trySend(ExplorerEffect.SaveSortOrder(targetSortOrder))
            }
            handleDirectoryError(current.value)
            return
        }
        if (pending != null) {
            pendingListing = pending
        }
        val path = initial.currentPath
        val initialSearchMode = initial.searchMode
        val initialSearchString = initial.searchString
        val useShownMembership = pending == null && initial.searchMode && initial.initialized
        val shown = initial.items
        val generation = sortGeneration
        current.value = current.value.copy(sortOrder = targetSortOrder)
        if (targetSortOrder > 0) {
            effectsChannel.trySend(ExplorerEffect.SaveSortOrder(targetSortOrder))
        }
        sortJob =
            viewModelScope.launch {
                val prepared =
                    withContext(sortDispatcher) {
                        ExplorerLogic.prepareSortedSelection(
                            content = source,
                            sortById = sortById,
                            sortOrderId = sortOrderId,
                            searchMode = useShownMembership,
                            shownItems = if (useShownMembership) shown else emptyList(),
                        )
                    }
                if (generation != sortGeneration) return@launch
                if (current.value.currentPath != path) return@launch
                val fullSorted = prepared.fullSorted
                val nextSortOrder = prepared.sortOrder
                if (pending != null) {
                    directory.set(path, fullSorted)
                    directoryRevision++
                    val resolved =
                        filterForLatestSearch(
                            fullSorted = fullSorted,
                            path = path,
                            isCurrent = { generation == sortGeneration },
                        ) ?: return@launch
                    val latest = resolved.first
                    val visible = resolved.second
                    val searchActive = latest.searchMode && latest.searchString != null
                    val selected =
                        consumeDeferredSelection(visible)
                            ?: if (searchActive) {
                                if (latest.items == visible) {
                                    filterSelectionByIdentity(latest.selectedItems, visible)
                                } else {
                                    emptyList()
                                }
                            } else if (pending.silent) {
                                filterSelectionByIdentity(latest.selectedItems, fullSorted)
                            } else {
                                emptyList()
                            }
                    current.value =
                        latest.copy(
                            items = visible,
                            selectedItems = selected,
                            sortOrder = nextSortOrder,
                            initialized = true,
                            loading = activeMutation?.pathWhenStarted == path,
                        )
                    if (pendingListing === pending) {
                        pendingListing = null
                    }
                    return@launch
                }
                directory.setContent(fullSorted)
                directoryRevision++
                val resolved =
                    filterForLatestSearch(
                        fullSorted = fullSorted,
                        path = path,
                        isCurrent = { generation == sortGeneration },
                        preservedSearchMode = initialSearchMode,
                        preservedSearchString = initialSearchString,
                        preservedVisible = if (useShownMembership) prepared.visible else null,
                    ) ?: return@launch
                val latest = resolved.first
                val visible = resolved.second
                val searchActive = latest.searchMode && latest.searchString != null
                val sameCapturedSearch =
                    latest.searchMode == initialSearchMode &&
                        latest.searchString == initialSearchString
                val selected =
                    consumeDeferredSelection(visible)
                        ?: if (!sameCapturedSearch && searchActive && latest.items != visible) {
                            emptyList()
                        } else {
                            latest.selectedItems
                        }
                val loadingOwnedElsewhere =
                    awaitingListingPath == path || activeMutation?.pathWhenStarted == path
                current.value =
                    latest.copy(
                        items = visible,
                        selectedItems = selected,
                        sortOrder = nextSortOrder,
                        initialized = true,
                        loading = loadingOwnedElsewhere,
                    )
            }
    }

    private fun createFolder(input: String) {
        val snapshot = current.value
        val newPath =
            ExplorerLogic.newDirectoryPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            ) ?: return
        val requestId = nextRequestId++
        val effect =
            ExplorerEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                requestId = requestId,
                startAtRoot = snapshot.startAtRoot,
            )
        current.value = snapshot.copy(loading = true, directoryError = null)
        enqueueMutation(effect, ExplorerMutation.MAKE_DIRECTORY, snapshot.currentPath, requestId)
    }

    private fun requestRename(item: FileItem) {
        current.value = current.value.copy(renameItem = item)
        effectsChannel.trySend(ExplorerEffect.ShowRenameDialog(item.name))
    }

    private fun submitRename(input: String) {
        val snapshot = current.value
        val item = snapshot.renameItem ?: return
        if (item.name == input) return
        val newPath =
            ExplorerLogic.renameTargetPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            )
        val requestId = nextRequestId++
        val effect =
            ExplorerEffect.RenameFile(
                oldPath = item.path,
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                requestId = requestId,
                startAtRoot = snapshot.startAtRoot,
            )
        current.value =
            snapshot.copy(
                selectedItems = emptyList(),
                renameItem = null,
                loading = true,
                directoryError = null,
            )
        enqueueMutation(effect, ExplorerMutation.RENAME, snapshot.currentPath, requestId)
    }

    private fun enqueueMutation(
        effect: ExplorerEffect,
        mutation: ExplorerMutation,
        pathWhenStarted: String,
        requestId: Long,
    ) {
        val pending =
            PendingMutation(
                effect = effect,
                mutation = mutation,
                pathWhenStarted = pathWhenStarted,
                id = requestId,
            )
        if (activeMutation == null) {
            activeMutation = pending
            effectsChannel.trySend(effect)
        } else {
            mutationQueue.addLast(pending)
        }
    }

    private fun startNextQueuedMutation() {
        val next = mutationQueue.removeFirstOrNull() ?: return
        activeMutation = next
        if (next.pathWhenStarted == current.value.currentPath) {
            current.value = current.value.copy(loading = true)
        }
        effectsChannel.trySend(next.effect)
    }

    private fun onMutationFinished(event: ExplorerEvent.MutationFinished) {
        val active = activeMutation ?: return
        if (event.requestId <= 0L || active.id != event.requestId) return
        activeMutation = null
        val toast =
            when (event.mutation) {
                ExplorerMutation.RENAME -> {
                    if (event.success) ExplorerToast.FILE_RENAMED else ExplorerToast.RENAME_FAILED
                }

                ExplorerMutation.MAKE_DIRECTORY -> {
                    if (event.success) {
                        ExplorerToast.FOLDER_CREATED
                    } else {
                        ExplorerToast.FOLDER_CREATION_FAILED
                    }
                }
            }
        effectsChannel.trySend(ExplorerEffect.ShowToast(toast))
        val snapshot = current.value
        if (event.pathWhenStarted != snapshot.currentPath) {
            directory.removePathFromCache(event.pathWhenStarted)
        } else {
            reloadCurrent(silent = true)
        }
        startNextQueuedMutation()
    }

    private fun requestDelete(items: List<FileItem>) {
        if (items.isEmpty()) return
        effectsChannel.trySend(ExplorerEffect.ShowDeleteDialog(items.toList()))
    }

    private fun confirmDelete(items: List<FileItem>) {
        val snapshot = current.value
        current.value = snapshot.copy(selectedItems = emptyList())
        if (items.isNotEmpty()) {
            effectsChannel.trySend(
                ExplorerEffect.QueueDelete(
                    items = items.toList(),
                    path = snapshot.currentPath,
                    startAtRoot = snapshot.startAtRoot,
                ),
            )
        }
        effectsChannel.trySend(ExplorerEffect.ShowToast(ExplorerToast.DELETING_INFO))
    }

    private fun requestDownload(items: List<FileItem>) {
        if (items.isEmpty()) return
        current.value = current.value.copy(downloadList = items.toList())
        effectsChannel.trySend(ExplorerEffect.LaunchDownloadPicker)
    }

    private fun clearDownloadList() {
        val snapshot = current.value
        if (snapshot.downloadList.isEmpty()) return
        current.value = snapshot.copy(downloadList = emptyList())
    }

    private fun completeDownload(selectedPath: String) {
        val snapshot = current.value
        val downloads = snapshot.downloadList
        current.value =
            snapshot.copy(
                selectedItems = emptyList(),
                downloadList = emptyList(),
            )
        if (downloads.isNotEmpty()) {
            effectsChannel.trySend(ExplorerEffect.QueueDownloads(downloads, selectedPath))
        }
    }

    private fun queueUploads(paths: List<String>) {
        if (paths.isEmpty()) return
        val snapshot = current.value
        effectsChannel.trySend(
            ExplorerEffect.QueueUploads(
                paths.toList(),
                snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    private fun requestSync(path: String) {
        val snapshot = current.value
        val target =
            ExplorerLogic.syncTarget(snapshot.remoteName, path, snapshot.startAtRoot)
                ?: return
        current.value =
            snapshot.copy(
                syncRemotePath = path,
                syncTarget = target,
            )
        effectsChannel.trySend(ExplorerEffect.ShowSyncDialog(path))
    }

    private fun selectSyncDirection(direction: Int) {
        current.value = current.value.copy(syncDirection = direction)
        effectsChannel.trySend(ExplorerEffect.LaunchSyncPicker)
    }

    private fun completeSync(localPath: String) {
        val snapshot = current.value
        val remotePath = snapshot.syncRemotePath ?: return
        val target =
            snapshot.syncTarget
                ?.takeIf { it.isValid() && it.remoteName == snapshot.remoteName }
                ?: return
        effectsChannel.trySend(
            ExplorerEffect.QueueSync(
                remoteName = snapshot.remoteName,
                localPath = localPath,
                direction = snapshot.syncDirection,
                remotePath = remotePath,
                syncTarget = target,
            ),
        )
    }

    private fun startMove(items: List<FileItem>) {
        if (items.isEmpty()) return
        noteSelectionInteraction()
        val snapshot = current.value
        current.value =
            snapshot.copy(
                selectedItems = emptyList(),
                moveMode = true,
                moveItems = items.toList(),
                moveStartPath = snapshot.currentPath,
            )
    }

    private fun cancelMove() {
        deferredRestoredSelection = null
        val snapshot = current.value
        val moveStart = snapshot.moveStartPath
        if (moveStart == null || moveStart == snapshot.currentPath) {
            current.value =
                snapshot.copy(
                    moveMode = false,
                    moveItems = emptyList(),
                    selectedItems = emptyList(),
                    directoryError = null,
                )
            return
        }
        cancelAllContentJobs()
        pendingLoad = null
        awaitingListingPath = null
        effectsChannel.trySend(ExplorerEffect.CancelListing)
        val stack = ExplorerLogic.buildPathStack(snapshot.remoteName, moveStart)
        val breadcrumbs =
            ExplorerLogic.cancelMoveBreadcrumbs(
                snapshot.remoteName,
                snapshot.remoteDisplayName,
                moveStart,
            )
        effectsChannel.trySend(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
        val base =
            snapshot.copy(
                currentPath = moveStart,
                pathStack = stack,
                breadcrumbs = breadcrumbs,
                selectedItems = emptyList(),
                moveMode = false,
                moveItems = emptyList(),
                moveStartPath = null,
                directoryError = null,
            )
        if (directory.isPathInCache(moveStart)) {
            directory.restoreFromCache(moveStart)
            directoryRevision++
            current.value =
                base.copy(
                    items = directory.directoryContent.toList(),
                    initialized = true,
                    loading = false,
                )
        } else {
            directory.setPath(moveStart)
            directoryRevision++
            current.value =
                base.copy(
                    items = emptyList(),
                    initialized = false,
                    loading = true,
                )
            emitLoad(
                remoteName = base.remoteName,
                path = moveStart,
                startAtRoot = base.startAtRoot,
                silent = true,
            )
        }
    }

    private fun confirmMove() {
        val snapshot = current.value
        if (!snapshot.moveConfirmEnabled) return
        val items = snapshot.moveItems.toList()
        current.value =
            snapshot.copy(
                selectedItems = emptyList(),
                moveMode = false,
                moveItems = emptyList(),
                moveStartPath = null,
            )
        if (items.isEmpty()) {
            effectsChannel.trySend(ExplorerEffect.ShowToast(ExplorerToast.MOVE_FAILED))
            return
        }
        val sourceParentPath =
            ExplorerLogic.movedItemSourceParentPath(items.first(), snapshot.remoteName)
        effectsChannel.trySend(
            ExplorerEffect.QueueMove(
                items = items,
                destinationPath = snapshot.currentPath,
                sourceParentPath = sourceParentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
        effectsChannel.trySend(ExplorerEffect.ShowToast(ExplorerToast.MOVING_INFO))
    }

    private fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    ) {
        val snapshot = current.value
        val rootPath = ExplorerLogic.rootPath(snapshot.remoteName)
        val wasSearching = snapshot.searchMode
        val queryEmpty = snapshot.searchString.isNullOrEmpty()
        deferredRestoredSelection = null
        cancelAllContentJobs()
        pendingLoad = null
        awaitingListingPath = null
        directory.clear()
        directory.setPath(rootPath)
        directoryRevision++
        val breadcrumbs =
            ExplorerLogic.breadcrumbs(snapshot.remoteName, snapshot.remoteDisplayName, rootPath)
        current.value =
            snapshot.copy(
                currentPath = rootPath,
                pathStack = emptyList(),
                breadcrumbs = breadcrumbs,
                items = emptyList(),
                initialized = false,
                loading = true,
                searchMode = false,
                searchString = "",
                selectedItems = emptyList(),
                moveMode = false,
                moveItems = emptyList(),
                moveStartPath = null,
                startAtRoot = root,
                scrollPosition = null,
            )
        if (wasSearching) {
            effectsChannel.trySend(ExplorerEffect.HideSearch)
            if (!queryEmpty) {
                effectsChannel.trySend(ExplorerEffect.SetSearchQuery(""))
            }
        }
        effectsChannel.trySend(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
        emitLoad(
            remoteName = snapshot.remoteName,
            path = rootPath,
            startAtRoot = root,
            silent = false,
        )
        effectsChannel.trySend(
            ExplorerEffect.SaveGoToPreference(
                startAtRoot = root,
                isSetAsDefault = isSetAsDefault,
            ),
        )
    }

    private fun onContentChanged(
        remoteName: String?,
        paths: List<String?>,
    ) {
        if (!initialized) return
        if (remoteName != current.value.remoteName) return
        for (rawPath in paths.filterNotNull().distinct()) {
            if (directory.isPathInCache(rawPath)) {
                directory.removePathFromCache(rawPath)
            }
            val snapshot = current.value
            if (rawPath == snapshot.currentPath) {
                reloadCurrent(silent = true)
            }
        }
    }

    private fun reloadCurrent(silent: Boolean) {
        val snapshot = current.value
        if (snapshot.currentPath.isEmpty()) return
        val retryingError = snapshot.directoryError != null
        cancelAllContentJobs()
        current.value = snapshot.copy(loading = true, directoryError = null)
        effectsChannel.trySend(ExplorerEffect.CancelListing)
        emitLoad(
            remoteName = snapshot.remoteName,
            path = snapshot.currentPath,
            startAtRoot = snapshot.startAtRoot,
            silent = silent && !retryingError,
        )
    }

    private fun emitLoad(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
        silent: Boolean,
    ) {
        val requestId = nextRequestId++
        val effect =
            ExplorerEffect.LoadDirectory(
                remoteName = remoteName,
                path = path,
                startAtRoot = startAtRoot,
                silent = silent,
                requestId = requestId,
            )
        pendingLoad = PendingLoad(effect, requestId)
        awaitingListingPath = path
        effectsChannel.trySend(effect)
    }

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
        error: DirectoryListingError? = null,
    ) {
        if (!initialized) return
        val snapshot = current.value
        if (snapshot.currentPath != path) return
        pendingLoad = null
        awaitingListingPath = null
        cancelAllContentJobs()
        if (items == null) {
            if (silent) {
                if (snapshot.items.isEmpty() &&
                    directory.directoryContent.isEmpty() &&
                    snapshot.directoryError == null
                ) {
                    current.value = snapshot.copy(loading = true)
                    handleDirectoryError(current.value)
                    return
                }
                current.value = snapshot.copy(loading = false)
                resumeRestoredSearchAfterSilentFailure(current.value)
                return
            }
            current.value = snapshot.copy(loading = true)
            handleDirectoryError(
                current.value,
                if (error == DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE) {
                    ExplorerEffect.ShowLocalStorageUnavailable
                } else {
                    ExplorerEffect.ShowDirectoryError
                },
            )
            return
        }
        val sortOrder = snapshot.sortOrder
        val searchMode = snapshot.searchMode
        val searchString = snapshot.searchString
        val silentFetch = silent
        val pending = PendingListing(path, items.toList(), silent)
        pendingListing = pending
        current.value = snapshot.copy(loading = true)
        val generation = navigationGeneration
        navigationJob =
            viewModelScope.launch {
                val prepared =
                    withContext(sortDispatcher) {
                        ExplorerLogic.prepareDirectory(
                            items,
                            sortOrder,
                            searchMode,
                            searchString,
                        )
                    }
                if (generation != navigationGeneration) return@launch
                if (current.value.currentPath != path) return@launch
                directory.set(path, prepared.sorted)
                directoryRevision++
                val resolved =
                    filterForLatestSearch(
                        fullSorted = prepared.sorted,
                        path = path,
                        isCurrent = { generation == navigationGeneration },
                        preservedSearchMode = searchMode,
                        preservedSearchString = searchString,
                        preservedVisible = prepared.visible,
                    ) ?: return@launch
                val latest = resolved.first
                val visible = resolved.second
                val searchActive = latest.searchMode && latest.searchString != null
                val selected =
                    consumeDeferredSelection(visible)
                        ?: when {
                            searchActive -> {
                                if (latest.items == visible) {
                                    filterSelectionByIdentity(latest.selectedItems, visible)
                                } else {
                                    emptyList()
                                }
                            }

                            silentFetch -> {
                                filterSelectionByIdentity(latest.selectedItems, prepared.sorted)
                            }

                            else -> {
                                emptyList()
                            }
                        }
                current.value =
                    latest.copy(
                        items = visible,
                        initialized = true,
                        loading = activeMutation?.pathWhenStarted == path,
                        directoryError = null,
                        sortOrder = prepared.sortOrder,
                        selectedItems = selected,
                    )
                if (pendingListing === pending) {
                    pendingListing = null
                }
            }
    }

    /**
     * Resolves the latest search query against freshly committed directory
     * content. If the query/mode changes while filtering, the newest query is
     * filtered instead of abandoning the terminal loading/initialized commit.
     */
    private suspend fun filterForLatestSearch(
        fullSorted: List<FileItem>,
        path: String,
        isCurrent: () -> Boolean,
        preservedSearchMode: Boolean? = null,
        preservedSearchString: String? = null,
        preservedVisible: List<FileItem>? = null,
    ): Pair<ExplorerUiState, List<FileItem>>? {
        while (true) {
            if (!isCurrent()) return null
            val latest = current.value
            if (latest.currentPath != path) return null
            val searchMode = latest.searchMode
            val query = latest.searchString
            if (preservedVisible != null &&
                searchMode == preservedSearchMode &&
                query == preservedSearchString
            ) {
                return latest to preservedVisible
            }
            if (!searchMode || query == null) {
                return latest to fullSorted
            }
            val visible =
                withContext(sortDispatcher) {
                    ExplorerLogic.filterForSearch(fullSorted, query)
                }
            if (!isCurrent()) return null
            val checked = current.value
            if (checked.currentPath != path) return null
            if (checked.searchMode == searchMode && checked.searchString == query) {
                return checked to visible
            }
        }
    }

    private fun handleDirectoryError(
        snapshot: ExplorerUiState,
        effect: ExplorerEffect = ExplorerEffect.ShowDirectoryError,
    ) {
        deferredRestoredSelection = null
        val generation = navigationGeneration
        val path = snapshot.currentPath
        pendingErrorPath = path
        navigationJob =
            viewModelScope.launch {
                val prepared =
                    withContext(sortDispatcher) {
                        ExplorerLogic.prepareDirectory(
                            emptyList(),
                            snapshot.sortOrder,
                            false,
                            null,
                        )
                    }
                if (generation != navigationGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != path) return@launch
                if (pendingErrorPath == path) {
                    pendingErrorPath = null
                }
                directory.removePathFromCache(path)
                directory.setPath(path)
                directoryRevision++
                current.value =
                    latest.copy(
                        items = emptyList(),
                        initialized = true,
                        loading = false,
                        directoryError =
                            if (effect == ExplorerEffect.ShowLocalStorageUnavailable) {
                                ExplorerDirectoryError.LOCAL_STORAGE_UNAVAILABLE
                            } else {
                                ExplorerDirectoryError.GENERIC
                            },
                        sortOrder = prepared.sortOrder,
                        selectedItems = emptyList(),
                    )
                effectsChannel.trySend(effect)
            }
    }

    private fun filterSelectionByIdentity(
        selected: List<FileItem>,
        visible: List<FileItem>,
    ): List<FileItem> {
        if (selected.isEmpty()) return emptyList()
        val byIdentity = visible.associateBy(ExplorerLogic::identity)
        return selected.mapNotNull { byIdentity[ExplorerLogic.identity(it)] }
    }

    private fun consumeDeferredSelection(visible: List<FileItem>): List<FileItem>? {
        val selected = deferredRestoredSelection ?: return null
        deferredRestoredSelection = null
        return filterSelectionByIdentity(selected, visible)
    }

    private fun noteSelectionInteraction() {
        deferredRestoredSelection = null
    }

    private fun setDisplaySettings(event: ExplorerEvent.SetDisplaySettings) {
        current.value =
            current.value.copy(
                wrapFileNames = event.wrapFileNames,
                thumbnailsVisible = event.thumbnailsVisible,
                thumbnailSizeLimit = event.thumbnailSizeLimit,
            )
    }

    private fun cancelAllContentJobs() {
        pendingListing = null
        pendingErrorPath = null
        cancelNavigationJob()
        cancelSearchJob()
        cancelSortJob()
    }

    private fun cancelNavigationJob() {
        navigationJob?.cancel()
        navigationJob = null
        navigationGeneration++
    }

    private fun cancelSearchJob() {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
    }

    private fun cancelSortJob() {
        sortJob?.cancel()
        sortJob = null
        sortGeneration++
    }

    override fun onCleared() {
        cancelAllContentJobs()
        super.onCleared()
    }
}
