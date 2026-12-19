package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.DirectoryListingError
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.ui.ExplorerDirectoryError
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerPreparedDirectory
import ca.pkay.rcloneexplorer.ui.ExplorerPreparedSort
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Coordinates directory preparation, cached sorting, sort selection and failure
 * commits. All heavy sorting/filtering runs on [sortDispatcher].
 */
@Suppress("LongParameterList", "TooManyFunctions")
internal class ExplorerContentController(
    private val scope: CoroutineScope,
    private val sortDispatcher: CoroutineDispatcher,
    private val store: ExplorerDirectoryStore,
    private val jobs: ExplorerContentJobs,
    private val selection: ExplorerSelectionController,
    private val search: ExplorerSearchController,
    private val state: ExplorerStateStore,
    private val effects: ExplorerEffectDispatcher,
    private val activeMutationPath: () -> String?,
    private val awaitingListingPath: () -> String?,
) {
    private data class PendingListing(
        val path: String,
        val items: List<FileItem>,
        val silent: Boolean,
    )

    private data class SortRequest(
        val source: List<FileItem>,
        val sortById: Int,
        val sortOrderId: Int,
        val path: String,
        val initialSearchMode: Boolean,
        val initialSearchString: String?,
        val useShownMembership: Boolean,
        val shown: List<FileItem>,
        val pending: PendingListing?,
    )

    private var pendingListing: PendingListing? = null
    private var pendingErrorPath: String? = null
    private val indexLock = Any()
    private var indexedSource: List<FileItem>? = null
    private var indexedLocale: Locale? = null
    private var searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null

    val hasPendingListing: Boolean
        get() = pendingListing != null

    fun isPendingError(path: String): Boolean = pendingErrorPath == path

    fun isAwaitingCommit(path: String): Boolean = pendingListing?.path == path || pendingErrorPath == path

    fun cancelAllContentJobs() {
        pendingListing = null
        pendingErrorPath = null
        jobs.cancelAll()
    }

    fun onDirectoryLoaded(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
        error: DirectoryListingError?,
    ) {
        val snapshot = state.current()
        cancelAllContentJobs()
        if (items == null) {
            handleMissingListing(snapshot, silent, error)
            return
        }
        val pending = PendingListing(path, items.toList(), silent)
        pendingListing = pending
        state.set(snapshot.copy(loading = true))
        launchPreparedListing(path, items, snapshot, pending)
    }

    fun scheduleCachedSort(
        path: String,
        cached: List<FileItem>,
        sortOrder: Int,
        loadingWhenFinished: Boolean,
    ) {
        jobs.launchNavigation(scope) nav@{ generation ->
            val prepared =
                withContext(sortDispatcher) {
                    ExplorerLogic.prepareDirectory(
                        cached,
                        sortOrder,
                        false,
                        null,
                    )
                }
            if (generation != jobs.navigationGeneration) return@nav
            if (state.current().currentPath != path) return@nav
            store.setContent(prepared.sorted, refreshTimestamp = false)
            val resolved =
                filterForLatestSearch(
                    fullSorted = prepared.sorted,
                    path = path,
                    isCurrent = { generation == jobs.navigationGeneration },
                ) ?: return@nav
            commitCachedSort(resolved, prepared, loadingWhenFinished)
        }
    }

    fun sortSelected(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val initial = state.current()
        val pending = pendingListing?.takeIf { it.path == initial.currentPath }
        val pendingError = pendingErrorPath == initial.currentPath
        val source = pending?.items ?: store.contentCopy
        if (!pendingError && source.isEmpty()) return
        val targetSortOrder = ExplorerLogic.sortTokenForSelection(sortById, sortOrderId)
        val useShownMembership =
            pending == null &&
                initial.searchMode &&
                initial.initialized &&
                !jobs.hasActiveSearch
        cancelAllContentJobs()
        if (pendingError) {
            state.set(state.current().copy(sortOrder = targetSortOrder))
            if (targetSortOrder > 0) {
                effects.send(ExplorerEffect.SaveSortOrder(targetSortOrder))
            }
            handleDirectoryError(state.current())
            return
        }
        if (pending != null) {
            pendingListing = pending
        }
        val request =
            SortRequest(
                source = source,
                sortById = sortById,
                sortOrderId = sortOrderId,
                path = initial.currentPath,
                initialSearchMode = initial.searchMode,
                initialSearchString = initial.searchString,
                useShownMembership = useShownMembership,
                shown = initial.items,
                pending = pending,
            )
        state.set(state.current().copy(sortOrder = targetSortOrder))
        if (targetSortOrder > 0) {
            effects.send(ExplorerEffect.SaveSortOrder(targetSortOrder))
        }
        launchSort(request)
    }

    private fun launchPreparedListing(
        path: String,
        items: List<FileItem>,
        snapshot: ExplorerUiState,
        pending: PendingListing,
    ) {
        val sortOrder = snapshot.sortOrder
        val searchMode = snapshot.searchMode
        val searchString = snapshot.searchString
        jobs.launchNavigation(scope) nav@{ generation ->
            val prepared =
                withContext(sortDispatcher) {
                    val context = coroutineContext
                    val check = { context.ensureActive() }
                    check()
                    ExplorerLogic.prepareDirectory(
                        items,
                        sortOrder,
                        searchMode,
                        searchString,
                        check,
                    )
                }
            if (generation != jobs.navigationGeneration) return@nav
            if (state.current().currentPath != path) return@nav
            store.set(path, prepared.sorted)
            val resolved =
                filterForLatestSearch(
                    fullSorted = prepared.sorted,
                    path = path,
                    isCurrent = { generation == jobs.navigationGeneration },
                    preservedSearchMode = searchMode,
                    preservedSearchString = searchString,
                    preservedVisible = prepared.visible,
                ) ?: return@nav
            commitLoadedListing(path, prepared, resolved, pending)
        }
    }

    private fun commitLoadedListing(
        path: String,
        prepared: ExplorerPreparedDirectory,
        resolved: Pair<ExplorerUiState, List<FileItem>>,
        pending: PendingListing,
    ) {
        val latest = resolved.first
        val visible = resolved.second
        val searchActive = latest.searchMode && latest.searchString != null
        val selected =
            selection.consumeDeferredSelection(visible)
                ?: when {
                    searchActive -> {
                        if (latest.items == visible) {
                            selection.filterSelectionByIdentity(latest.selectedItems, visible)
                        } else {
                            emptyList()
                        }
                    }

                    pending.silent -> {
                        selection.filterSelectionByIdentity(latest.selectedItems, prepared.sorted)
                    }

                    else -> {
                        emptyList()
                    }
                }
        state.set(
            latest.copy(
                items = visible,
                initialized = true,
                loading = activeMutationPath() == path,
                directoryError = null,
                sortOrder = prepared.sortOrder,
                selectedItems = selected,
            ),
        )
        if (pendingListing === pending) {
            pendingListing = null
        }
    }

    private fun commitCachedSort(
        resolved: Pair<ExplorerUiState, List<FileItem>>,
        prepared: ExplorerPreparedDirectory,
        loadingWhenFinished: Boolean,
    ) {
        val latest = resolved.first
        val visible = resolved.second
        val searchActive = latest.searchMode && latest.searchString != null
        val selected =
            if (searchActive && latest.items != visible) {
                emptyList()
            } else {
                latest.selectedItems
            }
        state.set(
            latest.copy(
                items = visible,
                selectedItems = selected,
                initialized = true,
                sortOrder = prepared.sortOrder,
                loading = if (latest.loading) loadingWhenFinished else latest.loading,
                directoryError = null,
            ),
        )
    }

    private fun launchSort(request: SortRequest) {
        jobs.launchSort(scope) sort@{ generation ->
            val prepared =
                withContext(sortDispatcher) {
                    ExplorerLogic.prepareSortedSelection(
                        content = request.source,
                        sortById = request.sortById,
                        sortOrderId = request.sortOrderId,
                        searchMode = request.useShownMembership,
                        shownItems = if (request.useShownMembership) request.shown else emptyList(),
                    )
                }
            if (generation != jobs.sortGeneration) return@sort
            if (state.current().currentPath != request.path) return@sort
            if (request.pending != null) {
                applyPendingSort(request, prepared, generation)
            } else {
                applyNormalSort(request, prepared, generation)
            }
        }
    }

    private suspend fun applyPendingSort(
        request: SortRequest,
        prepared: ExplorerPreparedSort,
        generation: Long,
    ) {
        val pending = request.pending ?: return
        val path = request.path
        val fullSorted = prepared.fullSorted
        val nextSortOrder = prepared.sortOrder
        store.set(path, fullSorted)
        val resolved =
            filterForLatestSearch(
                fullSorted = fullSorted,
                path = path,
                isCurrent = { generation == jobs.sortGeneration },
            ) ?: return
        val latest = resolved.first
        val visible = resolved.second
        val searchActive = latest.searchMode && latest.searchString != null
        val selected =
            selection.consumeDeferredSelection(visible)
                ?: if (searchActive) {
                    if (latest.items == visible) {
                        selection.filterSelectionByIdentity(latest.selectedItems, visible)
                    } else {
                        emptyList()
                    }
                } else if (pending.silent) {
                    selection.filterSelectionByIdentity(latest.selectedItems, fullSorted)
                } else {
                    emptyList()
                }
        state.set(
            latest.copy(
                items = visible,
                selectedItems = selected,
                sortOrder = nextSortOrder,
                initialized = true,
                loading = activeMutationPath() == path,
            ),
        )
        if (pendingListing === pending) {
            pendingListing = null
        }
    }

    private suspend fun applyNormalSort(
        request: SortRequest,
        prepared: ExplorerPreparedSort,
        generation: Long,
    ) {
        val path = request.path
        val fullSorted = prepared.fullSorted
        val nextSortOrder = prepared.sortOrder
        store.setContent(fullSorted, refreshTimestamp = false)
        val resolved =
            filterForLatestSearch(
                fullSorted = fullSorted,
                path = path,
                isCurrent = { generation == jobs.sortGeneration },
                preservedSearchMode = request.initialSearchMode,
                preservedSearchString = request.initialSearchString,
                preservedVisible = if (request.useShownMembership) prepared.visible else null,
            ) ?: return
        val latest = resolved.first
        val visible = resolved.second
        val searchActive = latest.searchMode && latest.searchString != null
        val sameCapturedSearch =
            latest.searchMode == request.initialSearchMode &&
                latest.searchString == request.initialSearchString
        val selected =
            selection.consumeDeferredSelection(visible)
                ?: if (!sameCapturedSearch && searchActive && latest.items != visible) {
                    emptyList()
                } else {
                    latest.selectedItems
                }
        val loadingOwnedElsewhere =
            awaitingListingPath() == path || activeMutationPath() == path
        state.set(
            latest.copy(
                items = visible,
                selectedItems = selected,
                sortOrder = nextSortOrder,
                initialized = true,
                loading = loadingOwnedElsewhere,
            ),
        )
    }

    private fun handleMissingListing(
        snapshot: ExplorerUiState,
        silent: Boolean,
        error: DirectoryListingError?,
    ) {
        if (silent) {
            if (snapshot.items.isEmpty() &&
                store.content.isEmpty() &&
                snapshot.directoryError == null
            ) {
                state.set(snapshot.copy(loading = true))
                handleDirectoryError(state.current())
                return
            }
            state.set(snapshot.copy(loading = false))
            search.resumeRestoredSearchAfterSilentFailure(state.current())
            return
        }
        state.set(snapshot.copy(loading = true))
        handleDirectoryError(
            state.current(),
            if (error == DirectoryListingError.LOCAL_STORAGE_UNAVAILABLE) {
                ExplorerEffect.ShowLocalStorageUnavailable
            } else {
                ExplorerEffect.ShowDirectoryError
            },
        )
    }

    /**
     * Resolves the latest search query against freshly committed directory
     * content. If the query/mode changes while filtering, the newest query is
     * filtered instead of abandoning the terminal loading/initialized commit.
     */
    @Suppress("ReturnCount")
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
            val latest = state.current()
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
                    val context = coroutineContext
                    val check = { context.ensureActive() }
                    check()
                    val index = searchIndexFor(fullSorted, check)
                    ExplorerLogic.filterForSearch(fullSorted, query, index, check)
                }
            if (!isCurrent()) return null
            val checked = state.current()
            if (checked.currentPath != path) return null
            if (checked.searchMode == searchMode && checked.searchString == query) {
                return checked to visible
            }
        }
    }

    private fun searchIndexFor(
        source: List<FileItem>,
        cancellationCheck: () -> Unit,
    ): DirectoryOrganizer.SearchKeyIndex<FileItem> {
        synchronized(indexLock) {
            val locale = Locale.getDefault()
            val cached = searchIndex
            if (cached != null && indexedSource === source && indexedLocale == locale) {
                return cached
            }
            val built = DirectoryOrganizer.searchIndex(source, locale, cancellationCheck)
            indexedSource = source
            indexedLocale = locale
            searchIndex = built
            return built
        }
    }

    private fun handleDirectoryError(
        snapshot: ExplorerUiState,
        effect: ExplorerEffect = ExplorerEffect.ShowDirectoryError,
    ) {
        selection.clearDeferred()
        val path = snapshot.currentPath
        pendingErrorPath = path
        jobs.launchNavigation(scope) nav@{ generation ->
            val prepared =
                withContext(sortDispatcher) {
                    ExplorerLogic.prepareDirectory(
                        emptyList(),
                        snapshot.sortOrder,
                        false,
                        null,
                    )
                }
            if (generation != jobs.navigationGeneration) return@nav
            val latest = state.current()
            if (latest.currentPath != path) return@nav
            if (pendingErrorPath == path) {
                pendingErrorPath = null
            }
            store.removePathFromCache(path)
            store.setPath(path)
            state.set(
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
                ),
            )
            effects.send(effect)
        }
    }
}
