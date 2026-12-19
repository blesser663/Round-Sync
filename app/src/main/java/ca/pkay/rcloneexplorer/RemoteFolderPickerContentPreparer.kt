package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerEffect
import ca.pkay.rcloneexplorer.util.ExplorerSorting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs picker search, sort and listing preparation off the caller thread. */
internal class RemoteFolderPickerContentPreparer(
    private val directory: DirectoryObject,
    private val current: MutableStateFlow<RemoteFolderPickerViewModel.UiState>,
    private val effectsChannel: Channel<RemoteFolderPickerEffect>,
    private val scope: CoroutineScope,
    private val sortDispatcher: CoroutineDispatcher,
    private val searchDebounceMillis: Long,
) {
    private data class SortRequest(
        val source: List<FileItem>,
        val selection: PickerSortSelection,
        val path: String,
        val initialQuery: String?,
        val generation: Long,
    )

    private data class ListingLaunch(
        val path: String,
        val source: List<FileItem>,
        val initialQuery: String?,
        val sortOrder: Int,
        val sortOnLoad: Boolean,
        val onPrepared: (PickerPreparedDirectory) -> Unit,
    )

    private var searchJob: Job? = null
    private var sortJob: Job? = null
    private var listingJob: Job? = null
    private var searchGeneration = 0L
    private var sortGeneration = 0L
    private var listingGeneration = 0L
    private var sortSelectionVersion = 0L
    private var pendingSortSelection: PickerSortSelection? = null
    private var explicitSortSelection: PickerSortSelection? = null

    fun searchDirContent(search: String) {
        cancelSearch()
        val snapshot = current.value
        if (listingJob?.isActive == true) {
            current.value = snapshot.copy(searchString = search)
            return
        }
        if (search.isEmpty()) {
            val content = directory.directoryContent.toList()
            current.value =
                snapshot.copy(
                    items = content,
                    searchString = search,
                    selectedItems = if (snapshot.items != content) emptyList() else snapshot.selectedItems,
                    contentRevision = snapshot.contentRevision + 1,
                )
            return
        }
        val source = directory.directoryContent.toList()
        val path = snapshot.currentPath
        val generation = searchGeneration
        current.value = snapshot.copy(searchString = search)
        searchJob =
            scope.launch {
                val results =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        check()
                        if (searchDebounceMillis > 0L) {
                            delay(searchDebounceMillis)
                        }
                        check()
                        val index = RemoteFolderPickerListingSupport.searchIndexFor(source, check)
                        index.filter(search, check)
                    }
                if (generation != searchGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != path) return@launch
                if (latest.searchString != search) return@launch
                if (!RemoteFolderPickerListingSupport.sameItems(directory.directoryContent, source)) return@launch
                val changed = latest.items != results
                current.value =
                    latest.copy(
                        items = results,
                        searchString = search,
                        selectedItems = if (changed) emptyList() else latest.selectedItems,
                        contentRevision = latest.contentRevision + 1,
                    )
            }
    }

    fun sortBySelection(
        sortById: Int,
        sortOrderId: Int,
    ) {
        val snapshot = current.value
        cancelSearch()
        cancelSort()
        val requestedSortOrder = ExplorerSorting.sortTokenForSelection(sortById, sortOrderId)
        val effectiveSortOrder = requestedSortOrder ?: snapshot.sortOrder
        if (snapshot.sortOrder != effectiveSortOrder) {
            current.value = snapshot.copy(sortOrder = effectiveSortOrder)
        }
        effectsChannel.trySend(RemoteFolderPickerEffect.SaveSortOrder(effectiveSortOrder))
        if (listingJob?.isActive == true) {
            if (requestedSortOrder != null) {
                explicitSortSelection =
                    PickerSortSelection(sortById, sortOrderId, effectiveSortOrder)
                sortSelectionVersion++
                pendingSortSelection =
                    PickerSortSelection(sortById, sortOrderId, effectiveSortOrder)
            } else {
                explicitSortSelection = null
            }
            return
        }
        explicitSortSelection = null
        val source = directory.directoryContent.toList()
        if (source.isEmpty()) return
        val request =
            SortRequest(
                source = source,
                selection = PickerSortSelection(sortById, sortOrderId, effectiveSortOrder),
                path = snapshot.currentPath,
                initialQuery = RemoteFolderPickerListingSupport.queryFor(snapshot),
                generation = sortGeneration,
            )
        sortJob = scope.launch { applySort(request) }
    }

    private suspend fun applySort(request: SortRequest) {
        val source = request.source
        var result =
            withContext(sortDispatcher) {
                val context = coroutineContext
                val check = { context.ensureActive() }
                check()
                RemoteFolderPickerListingSupport.sortForSelection(
                    source = source,
                    selection = request.selection,
                    query = request.initialQuery,
                    cancellationCheck = check,
                )
            }
        var query = request.initialQuery
        var active = true
        while (active) {
            val latest = current.value
            val stale =
                request.generation != sortGeneration ||
                    latest.currentPath != request.path ||
                    !RemoteFolderPickerListingSupport.sameItems(directory.directoryContent, source)
            if (stale) {
                active = false
            } else {
                val latestQuery = RemoteFolderPickerListingSupport.queryFor(latest)
                if (latestQuery != query) {
                    query = latestQuery
                    val previous = result
                    result =
                        withContext(sortDispatcher) {
                            val context = coroutineContext
                            val check = { context.ensureActive() }
                            check()
                            previous.copy(
                                visible =
                                    RemoteFolderPickerListingSupport.filterList(
                                        previous.sorted,
                                        latestQuery,
                                        check,
                                    ),
                            )
                        }
                } else {
                    directory.setContent(result.sorted, refreshTimestamp = false)
                    current.value =
                        latest.copy(
                            items = result.visible,
                            sortOrder = result.sortOrder,
                            contentRevision = latest.contentRevision + 1,
                        )
                    active = false
                }
            }
        }
    }

    fun prepareLoadedDirectory(
        path: String,
        items: List<FileItem>,
        sortOrder: Int,
        onPrepared: (PickerPreparedDirectory) -> Unit,
    ) = launchListing(
        ListingLaunch(
            path = path,
            source = items,
            initialQuery = RemoteFolderPickerListingSupport.queryFor(current.value),
            sortOrder = sortOrder,
            sortOnLoad = true,
            onPrepared = onPrepared,
        ),
    )

    fun prepareRestoredContent(
        path: String,
        items: List<FileItem>,
        initialQuery: String,
        sortOrder: Int,
        onPrepared: (PickerPreparedDirectory) -> Unit,
    ) = launchListing(
        ListingLaunch(
            path = path,
            source = items,
            initialQuery = initialQuery,
            sortOrder = sortOrder,
            sortOnLoad = false,
            onPrepared = onPrepared,
        ),
    )

    private fun launchListing(launch: ListingLaunch) {
        val explicitSelection = explicitSortSelection?.takeIf { it.fallbackSortOrder == launch.sortOrder }
        explicitSortSelection = null
        cancelSearch()
        cancelSort()
        cancelListing()
        val generation = listingGeneration
        listingJob =
            scope.launch {
                val (items, initialPrepared) =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        RemoteFolderPickerListingSupport.prepareListing(
                            PickerListingRequest(
                                source = launch.source,
                                explicitSelection = explicitSelection,
                                initialQuery = launch.initialQuery,
                                sortOrder = launch.sortOrder,
                                sortOnLoad = launch.sortOnLoad,
                            ),
                            check,
                        )
                    }
                prepareAndCommitListing(
                    launch = launch,
                    generation = generation,
                    items = items,
                    initialPrepared = initialPrepared,
                )
            }
    }

    @Suppress("ReturnCount")
    private suspend fun prepareAndCommitListing(
        launch: ListingLaunch,
        generation: Long,
        items: List<FileItem>,
        initialPrepared: PickerPreparedDirectory,
    ) {
        var prepared = initialPrepared
        var preparedSelectionVersion = 0L
        var preparedQuery = launch.initialQuery
        while (true) {
            val latest = current.value
            if (generation != listingGeneration || latest.currentPath != launch.path) return
            val latestQuery = RemoteFolderPickerListingSupport.queryFor(latest)
            val selectionVersion = sortSelectionVersion
            val selection = pendingSortSelection
            val selected = selection?.takeIf { selectionVersion != preparedSelectionVersion }
            val queryChanged = latestQuery != preparedQuery
            if (selected == null && !queryChanged) {
                cancelSearch()
                cancelSort()
                pendingSortSelection = null
                explicitSortSelection = null
                launch.onPrepared(prepared)
                return
            }
            val previous = prepared
            val next =
                withContext(sortDispatcher) {
                    val context = coroutineContext
                    val check = { context.ensureActive() }
                    check()
                    if (selected != null) {
                        RemoteFolderPickerListingSupport.sortForSelection(items, selected, latestQuery, check)
                    } else {
                        previous.copy(
                            visible =
                                RemoteFolderPickerListingSupport.filterList(
                                    previous.sorted,
                                    latestQuery,
                                    check,
                                ),
                        )
                    }
                }
            if (generation != listingGeneration) return
            prepared = next
            preparedQuery = latestQuery
            if (selected != null) {
                preparedSelectionVersion = selectionVersion
            }
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
    }

    fun cancelSort() {
        sortJob?.cancel()
        sortJob = null
        sortGeneration++
    }

    fun cancelListing() {
        listingJob?.cancel()
        listingJob = null
        listingGeneration++
        sortSelectionVersion = 0L
        pendingSortSelection = null
        explicitSortSelection = null
    }
}
