package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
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
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

/** Mutates picker presentation, search, sorting, selection and scroll state. */
@Suppress("TooManyFunctions", "LongParameterList")
internal class RemoteFolderPickerDisplayController(
    private val directory: DirectoryObject,
    private val current: MutableStateFlow<RemoteFolderPickerViewModel.UiState>,
    private val effectsChannel: Channel<RemoteFolderPickerEffect>,
    private val scope: CoroutineScope,
    private val sortDispatcher: CoroutineDispatcher,
    private val searchDebounceMillis: Long,
) {
    internal data class PreparedDirectory(
        val sorted: List<FileItem>,
        val visible: List<FileItem>,
        val sortOrder: Int,
    )

    private data class SortRequest(
        val source: List<FileItem>,
        val sortById: Int,
        val sortOrderId: Int,
        val path: String,
        val fallbackSortOrder: Int,
        val initialQuery: String?,
        val generation: Long,
    )

    private data class SortSelection(
        val sortById: Int,
        val sortOrderId: Int,
        val fallbackSortOrder: Int,
    )

    private var searchJob: Job? = null
    private var sortJob: Job? = null
    private var listingJob: Job? = null
    private var searchGeneration = 0L
    private var sortGeneration = 0L
    private var listingGeneration = 0L
    private var sortSelectionVersion = 0L
    private var pendingSortSelection: SortSelection? = null
    private var explicitSortSelection: SortSelection? = null
    private val indexLock = Any()
    private var searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null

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
                        val index = searchIndexFor(source, check)
                        index.filter(search, check)
                    }
                if (generation != searchGeneration) return@launch
                val latest = current.value
                if (latest.currentPath != path) return@launch
                if (latest.searchString != search) return@launch
                if (!sameItems(directory.directoryContent, source)) return@launch
                val changed = latest.items != results
                current.value =
                    latest.copy(
                        items = results,
                        searchString = search,
                        selectedItems = if (changed) emptyList() else latest.selectedItems,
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
        explicitSortSelection =
            if (requestedSortOrder != null) {
                SortSelection(sortById, sortOrderId, effectiveSortOrder)
            } else {
                null
            }
        if (snapshot.sortOrder != effectiveSortOrder) {
            current.value = snapshot.copy(sortOrder = effectiveSortOrder)
        }
        effectsChannel.trySend(RemoteFolderPickerEffect.SaveSortOrder(effectiveSortOrder))
        if (listingJob?.isActive == true) {
            if (requestedSortOrder != null) {
                sortSelectionVersion++
                pendingSortSelection = SortSelection(sortById, sortOrderId, effectiveSortOrder)
            }
            return
        }
        val source = directory.directoryContent.toList()
        if (source.isEmpty()) return
        val request =
            SortRequest(
                source = source,
                sortById = sortById,
                sortOrderId = sortOrderId,
                path = snapshot.currentPath,
                fallbackSortOrder = effectiveSortOrder,
                initialQuery = queryFor(snapshot),
                generation = sortGeneration,
            )
        sortJob = scope.launch { applySort(request) }
    }

    @Suppress("ReturnCount")
    private suspend fun applySort(request: SortRequest) {
        val source = request.source
        var result =
            withContext(sortDispatcher) {
                val context = coroutineContext
                val check = { context.ensureActive() }
                check()
                sortForSelection(
                    source = source,
                    selection =
                        SortSelection(
                            sortById = request.sortById,
                            sortOrderId = request.sortOrderId,
                            fallbackSortOrder = request.fallbackSortOrder,
                        ),
                    query = request.initialQuery,
                    cancellationCheck = check,
                )
            }
        var query = request.initialQuery
        while (true) {
            if (request.generation != sortGeneration) return
            val latest = current.value
            if (latest.currentPath != request.path) return
            if (!sameItems(directory.directoryContent, source)) return
            val latestQuery = queryFor(latest)
            if (latestQuery != query) {
                query = latestQuery
                val previous = result
                result =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        check()
                        previous.copy(visible = filterList(previous.sorted, latestQuery, check))
                    }
                continue
            }
            directory.setContent(result.sorted)
            current.value =
                latest.copy(
                    items = result.visible,
                    sortOrder = result.sortOrder,
                )
            return
        }
    }

    fun prepareLoadedDirectory(
        path: String,
        items: List<FileItem>,
        sortOrder: Int,
        onPrepared: (PreparedDirectory) -> Unit,
    ) = launchListing(
        path = path,
        source = items,
        initialQuery = queryFor(current.value),
        sortOrder = sortOrder,
        sortOnLoad = true,
        onPrepared = onPrepared,
    )

    fun prepareRestoredContent(
        path: String,
        items: List<FileItem>,
        initialQuery: String,
        sortOrder: Int,
        onPrepared: (PreparedDirectory) -> Unit,
    ) = launchListing(
        path = path,
        source = items,
        initialQuery = initialQuery,
        sortOrder = sortOrder,
        sortOnLoad = false,
        onPrepared = onPrepared,
    )

    private fun launchListing(
        path: String,
        source: List<FileItem>,
        initialQuery: String?,
        sortOrder: Int,
        sortOnLoad: Boolean,
        onPrepared: (PreparedDirectory) -> Unit,
    ) {
        cancelPendingWork()
        val generation = listingGeneration
        val explicitSelection = explicitSortSelection?.takeIf { it.fallbackSortOrder == sortOrder }
        listingJob =
            scope.launch {
                val (items, initialPrepared) =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        prepareListing(
                            source = source,
                            explicitSelection = explicitSelection,
                            initialQuery = initialQuery,
                            sortOrder = sortOrder,
                            sortOnLoad = sortOnLoad,
                            cancellationCheck = check,
                        )
                    }
                prepareAndCommitListing(
                    path = path,
                    generation = generation,
                    items = items,
                    initialPrepared = initialPrepared,
                    initialQuery = initialQuery,
                    onPrepared = onPrepared,
                )
            }
    }

    @Suppress("ReturnCount")
    private suspend fun prepareAndCommitListing(
        path: String,
        generation: Long,
        items: List<FileItem>,
        initialPrepared: PreparedDirectory,
        initialQuery: String?,
        onPrepared: (PreparedDirectory) -> Unit,
    ) {
        var prepared = initialPrepared
        var preparedSelectionVersion = 0L
        var preparedQuery = initialQuery
        while (true) {
            if (generation != listingGeneration) return
            val latest = current.value
            if (latest.currentPath != path) return
            val latestQuery = queryFor(latest)
            val selectionVersion = sortSelectionVersion
            val selection = pendingSortSelection
            val selected = selection?.takeIf { selectionVersion != preparedSelectionVersion }
            val queryChanged = latestQuery != preparedQuery
            if (selected == null && !queryChanged) {
                cancelSearch()
                cancelSort()
                pendingSortSelection = null
                onPrepared(prepared)
                return
            }
            val previous = prepared
            val next =
                withContext(sortDispatcher) {
                    val context = coroutineContext
                    val check = { context.ensureActive() }
                    check()
                    if (selected != null) {
                        sortForSelection(items, selected, latestQuery, check)
                    } else {
                        previous.copy(visible = filterList(previous.sorted, latestQuery, check))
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

    private fun prepareListing(
        source: List<FileItem>,
        explicitSelection: SortSelection?,
        initialQuery: String?,
        sortOrder: Int,
        sortOnLoad: Boolean,
        cancellationCheck: () -> Unit,
    ): Pair<List<FileItem>, PreparedDirectory> {
        cancellationCheck()
        val items = source.toList()
        val prepared =
            when {
                explicitSelection != null -> {
                    sortForSelection(items, explicitSelection, initialQuery, cancellationCheck)
                }

                sortOnLoad -> {
                    prepareSorted(items, sortOrder, initialQuery, cancellationCheck)
                }

                else -> {
                    PreparedDirectory(
                        sorted = items,
                        visible = filterList(items, initialQuery, cancellationCheck),
                        sortOrder = sortOrder,
                    )
                }
            }
        return items to prepared
    }

    private fun sortForSelection(
        source: List<FileItem>,
        selection: SortSelection,
        query: String?,
        cancellationCheck: () -> Unit,
    ): PreparedDirectory {
        cancellationCheck()
        val mutable = source.toMutableList()
        val updatedSortOrder =
            ExplorerSorting.sortByDialogSelection(
                mutable,
                selection.sortById,
                selection.sortOrderId,
            )
        val sorted = mutable.toList()
        return PreparedDirectory(
            sorted = sorted,
            visible = filterList(sorted, query, cancellationCheck),
            sortOrder = updatedSortOrder ?: selection.fallbackSortOrder,
        )
    }

    private fun prepareSorted(
        source: List<FileItem>,
        sortOrder: Int,
        query: String?,
        cancellationCheck: () -> Unit,
    ): PreparedDirectory {
        cancellationCheck()
        val mutable = source.toMutableList()
        val updatedSortOrder = ExplorerSorting.sortCurrent(mutable, sortOrder)
        val sorted = mutable.toList()
        return PreparedDirectory(
            sorted = sorted,
            visible = filterList(sorted, query, cancellationCheck),
            sortOrder = updatedSortOrder,
        )
    }

    fun setDirectory(
        items: List<FileItem>,
        initialized: Boolean,
    ) {
        cancelPendingWork()
        current.value =
            current.value.copy(
                items = items.toList(),
                initialized = initialized,
                selectedItems = emptyList(),
            )
    }

    fun updateDirectory(items: List<FileItem>) {
        cancelPendingWork()
        val snapshot = items.toList()
        val state = current.value
        val selectedItems =
            if (state.selectedItems.isEmpty()) {
                emptyList()
            } else {
                val present =
                    Collections.newSetFromMap(IdentityHashMap<FileItem, Boolean>(snapshot.size))
                present.addAll(snapshot)
                state.selectedItems.filter { present.contains(it) }
            }
        current.value =
            state.copy(
                items = snapshot,
                initialized = true,
                selectedItems = selectedItems,
            )
    }

    fun setSortedItems(items: List<FileItem>) {
        cancelPendingWork()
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

    fun cancelPendingWork() {
        cancelSearch()
        cancelSort()
        cancelListing()
    }

    private fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
    }

    private fun cancelSort() {
        sortJob?.cancel()
        sortJob = null
        sortGeneration++
    }

    private fun cancelListing() {
        listingJob?.cancel()
        listingJob = null
        listingGeneration++
        sortSelectionVersion = 0L
        pendingSortSelection = null
    }

    private fun queryFor(state: RemoteFolderPickerViewModel.UiState): String? =
        if (state.searchMode) state.searchString.orEmpty() else null

    private fun filterList(
        source: List<FileItem>,
        query: String?,
        cancellationCheck: () -> Unit,
    ): List<FileItem> {
        if (query.isNullOrEmpty()) return ArrayList(source)
        val index = searchIndexFor(source, cancellationCheck)
        return index.filter(query, cancellationCheck)
    }

    private fun searchIndexFor(
        source: List<FileItem>,
        cancellationCheck: () -> Unit,
    ): DirectoryOrganizer.SearchKeyIndex<FileItem> {
        synchronized(indexLock) {
            val locale = Locale.getDefault()
            val cached = searchIndex
            if (cached != null && cached.locale == locale && sameItems(cached.items, source)) {
                return cached
            }
            val built = DirectoryOrganizer.searchIndex(source, locale, cancellationCheck)
            searchIndex = built
            return built
        }
    }

    private fun sameItems(
        left: List<FileItem>,
        right: List<FileItem>,
    ): Boolean =
        left === right ||
            (
                left.size == right.size &&
                    left.indices.all { index -> left[index] === right[index] }
            )
}
