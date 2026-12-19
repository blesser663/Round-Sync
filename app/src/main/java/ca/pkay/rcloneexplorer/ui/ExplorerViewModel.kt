package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.DirectoryListingError
import ca.pkay.rcloneexplorer.DirectoryViewModel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerActionController
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerContentController
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerContentJobs
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerDirectoryReset
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerDirectoryStore
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerEffectDispatcher
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerEventHost
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerEventRouter
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerMutationController
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerMutationQueue
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerRequestIds
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerScrollPositions
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerSearchController
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerSelectionController
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerStartReducer
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerStateStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Coordinates explorer navigation, cache, search/selection/move state and
 * background sorting/filtering. The fragment keeps the single
 * DirectoryViewModel listing boundary and performs platform side effects in
 * response to [ExplorerEffect]s.
 */
@Suppress("TooManyFunctions")
internal class ExplorerViewModel(
    private val sortDispatcher: CoroutineDispatcher = Dispatchers.Default,
    now: () -> Long = System::currentTimeMillis,
    searchDebounceMillis: Long = ExplorerSearchController.DEFAULT_SEARCH_DEBOUNCE_MILLIS,
) : ViewModel(),
    ExplorerEventHost {
    private data class NavigationRequest(
        val target: String,
        val stack: List<String>,
        val breadcrumbs: List<ExplorerBreadcrumb>,
        val restoreScroll: Boolean,
        val exitSearch: Boolean,
        val cancelListingCount: Int,
        val uncachedSilent: Boolean,
    )

    private val stateStore = ExplorerStateStore()
    val state = stateStore.flow

    private val store = ExplorerDirectoryStore(now)
    private val scrollPositions = ExplorerScrollPositions()
    private val selection = ExplorerSelectionController()
    private val mutationQueue = ExplorerMutationQueue()
    private val requestIds = ExplorerRequestIds()
    private val effectsDispatcher =
        ExplorerEffectDispatcher(
            ids = requestIds,
            activeMutationId = { mutationQueue.activeId },
        )
    val effects: Flow<ExplorerEffect> = effectsDispatcher.effects
    private val jobs = ExplorerContentJobs()

    private var initialized = false
    private var lastHandledListing: DirectoryViewModel.Listing? = null
    private var awaitingListingPath: String? = null

    private val searchController =
        ExplorerSearchController(
            scope = viewModelScope,
            sortDispatcher = sortDispatcher,
            store = store,
            jobs = jobs,
            selection = selection,
            state = stateStore,
            effects = effectsDispatcher,
            searchDebounceMillis = searchDebounceMillis,
        )
    private val contentController =
        ExplorerContentController(
            scope = viewModelScope,
            sortDispatcher = sortDispatcher,
            store = store,
            jobs = jobs,
            selection = selection,
            search = searchController,
            state = stateStore,
            effects = effectsDispatcher,
            activeMutationPath = { mutationQueue.activePathWhenStarted },
            awaitingListingPath = { awaitingListingPath },
        )
    private val mutationController =
        ExplorerMutationController(
            queue = mutationQueue,
            ids = requestIds,
            store = store,
            state = stateStore,
            effects = effectsDispatcher,
            reloadCurrent = { silent -> reloadCurrent(silent) },
        )
    private val actionController = ExplorerActionController(stateStore, effectsDispatcher)
    private val eventRouter =
        ExplorerEventRouter(
            host = this,
            state = stateStore,
            selection = selection,
            search = searchController,
            content = contentController,
            mutations = mutationController,
            actions = actionController,
            effects = effectsDispatcher,
        )

    /** Returns false when the same completed listing is replayed after view recreation. */
    fun claimListing(listing: DirectoryViewModel.Listing): Boolean {
        if (listing === lastHandledListing) return false
        lastHandledListing = listing
        effectsDispatcher.claimLoad(listing.remote, listing.path)
        return true
    }

    fun initialize(start: ExplorerStartState) {
        if (initialized) return
        initialized = true
        val plan = ExplorerStartReducer.plan(start)
        store.clear()
        when (val reset = plan.directoryReset) {
            is ExplorerDirectoryReset.SetContent -> {
                store.set(reset.path, reset.content)
            }

            is ExplorerDirectoryReset.ClearAndSetPath -> {
                store.clearAndSetPath(reset.path)
            }

            is ExplorerDirectoryReset.SetPath -> {
                store.setPath(reset.path)
            }
        }
        plan.deferredSelection?.let(selection::deferRestoredSelection)
        stateStore.set(plan.state)
        if (plan.shouldLoad) {
            emitLoad(
                remoteName = plan.state.remoteName,
                path = plan.path,
                startAtRoot = plan.state.startAtRoot,
                silent = false,
            )
        }
        val query = plan.searchQuery
        if (query != null) {
            effectsDispatcher.send(ExplorerEffect.SetSearchQuery(query))
            effectsDispatcher.send(ExplorerEffect.ShowSearch)
            plan.restoredSearchContent
                ?.takeIf { it.isNotEmpty() }
                ?.let { content ->
                    searchController.scheduleRestoredSearch(
                        path = plan.path,
                        content = content,
                        query = query,
                    )
                }
        }
    }

    fun onStart() {
        if (!initialized) return
        val snapshot = stateStore.current()
        if (snapshot.currentPath.isEmpty() || shouldSkipStart(snapshot)) return
        contentController.cancelAllContentJobs()
        stateStore.set(snapshot.copy(loading = true, directoryError = null))
        effectsDispatcher.send(ExplorerEffect.CancelListing)
        emitLoad(
            remoteName = snapshot.remoteName,
            path = snapshot.currentPath,
            startAtRoot = snapshot.startAtRoot,
            silent = true,
        )
    }

    private fun shouldSkipStart(snapshot: ExplorerUiState): Boolean {
        val awaitingWork =
            effectsDispatcher.hasPendingLoad ||
                contentController.hasPendingListing ||
                contentController.isPendingError(snapshot.currentPath)
        return (snapshot.loading && awaitingWork) ||
            store.isContentValid(snapshot.currentPath)
    }

    /**
     * Runs a consumed mutation request in the ViewModel scope so it survives view
     * recreation and finishes exactly once. The view only observes the result.
     */
    internal fun launchMutationWork(block: suspend () -> Unit): Job = viewModelScope.launch { block() }

    /** Marks in-flight view-bound work for replay after the view is recreated. */
    fun onViewDestroyed() {
        effectsDispatcher.onViewDestroyed()
    }

    /**
     * Re-emits only the unfinished listing request after view recreation. Mutations
     * are consumed exactly once by the view and must never be replayed, because their
     * runner owns the remote side effect across configuration changes.
     */
    fun onViewAvailable() {
        val snapshot = stateStore.current()
        effectsDispatcher.onViewAvailable(
            remoteName = snapshot.remoteName,
            currentPath = snapshot.currentPath,
            loading = snapshot.loading,
        )
    }

    fun onEvent(event: ExplorerEvent) {
        eventRouter.onEvent(event)
    }

    fun onBackPressed(
        fabOpen: Boolean = false,
        searchQueryEmpty: Boolean = true,
    ): Boolean {
        val snapshot = stateStore.current()
        return when {
            snapshot.moveMode -> {
                cancelMove()
                true
            }

            snapshot.selectedItems.isNotEmpty() -> {
                stateStore.set(selection.clearSelection(snapshot))
                true
            }

            snapshot.searchMode -> {
                searchController.toggleSearch(searchQueryEmpty)
                true
            }

            fabOpen -> {
                effectsDispatcher.send(ExplorerEffect.CloseFab)
                true
            }

            snapshot.pathStack.isEmpty() -> {
                false
            }

            else -> {
                navigateTo(
                    NavigationRequest(
                        target = snapshot.pathStack.last(),
                        stack = snapshot.pathStack.dropLast(1),
                        breadcrumbs = ExplorerLogic.removeLastBreadcrumb(snapshot.breadcrumbs),
                        restoreScroll = true,
                        exitSearch = false,
                        cancelListingCount = 2,
                        uncachedSilent = false,
                    ),
                )
                true
            }
        }
    }

    fun snapshotForSave(): ExplorerSnapshot {
        val snapshot = stateStore.current()
        val awaitingCommit = contentController.isAwaitingCommit(snapshot.currentPath)
        val items =
            if (awaitingCommit) {
                // Saved content must not resurrect stale entries while a new listing is sorting.
                emptyList()
            } else {
                store.contentCopy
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
                    selection.deferredSelectionOrNull() ?: snapshot.selectedItems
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

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
        error: DirectoryListingError? = null,
    ) {
        if (!initialized) return
        val snapshot = stateStore.current()
        if (snapshot.currentPath != path) return
        effectsDispatcher.clearPendingLoad()
        awaitingListingPath = null
        contentController.onDirectoryLoaded(path, items, silent, error)
    }

    override fun handleLoadedDirectory(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
    ) {
        onDirectoryLoaded(path, items, silent)
    }

    override fun openDirectory(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = stateStore.current()
        scrollPositions.record(snapshot.currentPath, position)
        val stack = snapshot.pathStack + snapshot.currentPath
        val breadcrumbs = snapshot.breadcrumbs + ExplorerBreadcrumb(item.name, item.path)
        navigateTo(
            NavigationRequest(
                target = item.path,
                stack = stack,
                breadcrumbs = breadcrumbs,
                restoreScroll = false,
                exitSearch = true,
                cancelListingCount = 1,
                uncachedSilent = false,
            ),
        )
    }

    override fun onBreadcrumbClicked(path: String) {
        effectsDispatcher.send(ExplorerEffect.CloseFab)
        var snapshot = stateStore.current()
        if (snapshot.searchMode) {
            val queryEmpty = snapshot.searchString.isNullOrEmpty()
            snapshot = searchController.exitSearchState(snapshot)
            stateStore.set(snapshot)
            searchController.emitExitSearchEffects(queryEmpty)
            if (snapshot.currentPath == path) return
        } else if (snapshot.currentPath == path) {
            return
        }
        val stack = ExplorerLogic.pathStackAfterBreadcrumb(snapshot.pathStack, path)
        val breadcrumbs = ExplorerLogic.removeBreadcrumbsUpTo(snapshot.breadcrumbs, path)
        navigateTo(
            NavigationRequest(
                target = path,
                stack = stack,
                breadcrumbs = breadcrumbs,
                restoreScroll = true,
                exitSearch = false,
                cancelListingCount = 1,
                uncachedSilent = false,
            ),
        )
    }

    private fun navigateTo(request: NavigationRequest) {
        val base = prepareNavigationBase(request)
        if (store.isPathInCache(request.target)) {
            navigateToCachedTarget(request, base)
        } else {
            navigateToUncachedTarget(request, base)
        }
    }

    private fun prepareNavigationBase(request: NavigationRequest): ExplorerUiState {
        val snapshot = stateStore.current()
        selection.clearDeferred()
        if (request.exitSearch && snapshot.searchMode) {
            searchController.emitExitSearchEffects(snapshot.searchString.isNullOrEmpty())
        }
        contentController.cancelAllContentJobs()
        effectsDispatcher.clearPendingLoad()
        awaitingListingPath = null
        repeat(request.cancelListingCount) {
            effectsDispatcher.send(ExplorerEffect.CancelListing)
        }
        effectsDispatcher.send(ExplorerEffect.ReplaceBreadcrumbs(request.breadcrumbs))
        var base =
            snapshot.copy(
                currentPath = request.target,
                pathStack = request.stack,
                breadcrumbs = request.breadcrumbs,
                selectedItems = emptyList(),
                directoryError = null,
            )
        if (request.exitSearch && snapshot.searchMode) {
            base = base.copy(searchMode = false, searchString = "")
        }
        if (request.restoreScroll) {
            val position = scrollPositions.positionFor(request.target)
            if (position != null) {
                base =
                    base.copy(
                        scrollPosition = position,
                        scrollOffset = 10,
                        scrollToken = base.scrollToken + 1,
                    )
            }
        }
        return base
    }

    private fun navigateToCachedTarget(
        request: NavigationRequest,
        base: ExplorerUiState,
    ) {
        val valid = store.isContentValid(request.target)
        store.restoreFromCache(request.target)
        val cached = store.contentCopy
        stateStore.set(
            base.copy(
                items = cached,
                initialized = true,
                loading = !valid,
            ),
        )
        contentController.scheduleCachedSort(
            path = request.target,
            cached = cached,
            sortOrder = base.sortOrder,
            loadingWhenFinished = !valid,
        )
        if (!valid) {
            emitLoad(
                remoteName = base.remoteName,
                path = request.target,
                startAtRoot = base.startAtRoot,
                silent = true,
            )
        }
    }

    private fun navigateToUncachedTarget(
        request: NavigationRequest,
        base: ExplorerUiState,
    ) {
        store.setPath(request.target)
        stateStore.set(
            base.copy(
                items = emptyList(),
                initialized = false,
                loading = true,
            ),
        )
        emitLoad(
            remoteName = base.remoteName,
            path = request.target,
            startAtRoot = base.startAtRoot,
            silent = request.uncachedSilent,
        )
    }

    override fun cancelMove() {
        selection.clearDeferred()
        val snapshot = stateStore.current()
        val moveStart = snapshot.moveStartPath
        if (moveStart == null || moveStart == snapshot.currentPath) {
            stateStore.set(selection.cancelMoveFields(snapshot, clearStartPath = false))
            return
        }
        contentController.cancelAllContentJobs()
        effectsDispatcher.clearPendingLoad()
        awaitingListingPath = null
        effectsDispatcher.send(ExplorerEffect.CancelListing)
        val stack = ExplorerLogic.buildPathStack(snapshot.remoteName, moveStart)
        val breadcrumbs =
            ExplorerLogic.cancelMoveBreadcrumbs(
                snapshot.remoteName,
                snapshot.remoteDisplayName,
                moveStart,
            )
        effectsDispatcher.send(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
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
        if (store.isPathInCache(moveStart)) {
            store.restoreFromCache(moveStart)
            stateStore.set(
                base.copy(
                    items = store.contentCopy,
                    initialized = true,
                    loading = false,
                ),
            )
        } else {
            store.setPath(moveStart)
            stateStore.set(
                base.copy(
                    items = emptyList(),
                    initialized = false,
                    loading = true,
                ),
            )
            emitLoad(
                remoteName = base.remoteName,
                path = moveStart,
                startAtRoot = base.startAtRoot,
                silent = true,
            )
        }
    }

    override fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    ) {
        val snapshot = stateStore.current()
        val rootPath = ExplorerLogic.rootPath(snapshot.remoteName)
        val wasSearching = snapshot.searchMode
        val queryEmpty = snapshot.searchString.isNullOrEmpty()
        selection.clearDeferred()
        contentController.cancelAllContentJobs()
        effectsDispatcher.clearPendingLoad()
        awaitingListingPath = null
        store.clearAndSetPath(rootPath)
        val breadcrumbs =
            ExplorerLogic.breadcrumbs(snapshot.remoteName, snapshot.remoteDisplayName, rootPath)
        stateStore.set(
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
            ),
        )
        if (wasSearching) {
            effectsDispatcher.send(ExplorerEffect.HideSearch)
            if (!queryEmpty) {
                effectsDispatcher.send(ExplorerEffect.SetSearchQuery(""))
            }
        }
        effectsDispatcher.send(ExplorerEffect.ReplaceBreadcrumbs(breadcrumbs))
        emitLoad(
            remoteName = snapshot.remoteName,
            path = rootPath,
            startAtRoot = root,
            silent = false,
        )
        effectsDispatcher.send(
            ExplorerEffect.SaveGoToPreference(
                startAtRoot = root,
                isSetAsDefault = isSetAsDefault,
            ),
        )
    }

    override fun onContentChanged(
        remoteName: String?,
        paths: List<String?>,
    ) {
        if (!initialized) return
        if (remoteName != stateStore.current().remoteName) return
        for (rawPath in paths.filterNotNull().distinct()) {
            if (store.isPathInCache(rawPath)) {
                store.removePathFromCache(rawPath)
            }
            val snapshot = stateStore.current()
            if (rawPath == snapshot.currentPath) {
                reloadCurrent(silent = true)
            }
        }
    }

    override fun reloadCurrent(silent: Boolean) {
        val snapshot = stateStore.current()
        if (snapshot.currentPath.isEmpty()) return
        val retryingError = snapshot.directoryError != null
        contentController.cancelAllContentJobs()
        stateStore.set(snapshot.copy(loading = true, directoryError = null))
        effectsDispatcher.send(ExplorerEffect.CancelListing)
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
        awaitingListingPath = path
        effectsDispatcher.emitLoad(
            remoteName = remoteName,
            path = path,
            startAtRoot = startAtRoot,
            silent = silent,
        )
    }

    override fun onCleared() {
        contentController.cancelAllContentJobs()
        super.onCleared()
    }
}
