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
    private data class SortResult(
        val sorted: List<FileItem>,
        val sortOrder: Int,
        val query: String?,
        val visible: List<FileItem>,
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

    private var searchJob: Job? = null
    private var sortJob: Job? = null
    private var searchGeneration = 0L
    private var sortGeneration = 0L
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
        val source = directory.directoryContent.toList()
        if (source.isEmpty()) {
            cancelSort()
            return
        }
        cancelSearch()
        cancelSort()
        val request =
            SortRequest(
                source = source,
                sortById = sortById,
                sortOrderId = sortOrderId,
                path = snapshot.currentPath,
                fallbackSortOrder = snapshot.sortOrder,
                initialQuery = if (snapshot.searchMode) snapshot.searchString.orEmpty() else null,
                generation = sortGeneration,
            )
        sortJob = scope.launch { applySort(request) }
    }

    @Suppress("ReturnCount")
    private suspend fun applySort(request: SortRequest) {
        val source = request.source
        val initial =
            withContext(sortDispatcher) {
                val context = coroutineContext
                val check = { context.ensureActive() }
                check()
                val mutable = source.toMutableList()
                val updatedSortOrder =
                    ExplorerSorting.sortByDialogSelection(mutable, request.sortById, request.sortOrderId)
                val sorted = mutable.toList()
                val effectiveSortOrder = updatedSortOrder ?: request.fallbackSortOrder
                val visible = filterVisible(sorted, request.initialQuery, check)
                SortResult(sorted, effectiveSortOrder, request.initialQuery, visible)
            }
        val sorted = initial.sorted
        var query = initial.query
        var visible = initial.visible
        while (true) {
            if (request.generation != sortGeneration) return
            val latest = current.value
            if (latest.currentPath != request.path) return
            if (!sameItems(directory.directoryContent, source)) return
            val latestQuery = if (latest.searchMode) latest.searchString.orEmpty() else null
            if (latestQuery != query) {
                query = latestQuery
                visible =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        check()
                        filterVisible(sorted, query, check)
                    }
                continue
            }
            directory.setContent(sorted)
            current.value =
                latest.copy(
                    items = visible,
                    sortOrder = initial.sortOrder,
                )
            effectsChannel.trySend(RemoteFolderPickerEffect.SaveSortOrder(initial.sortOrder))
            return
        }
    }

    fun setDirectory(
        items: List<FileItem>,
        initialized: Boolean,
    ) {
        cancelSearch()
        cancelSort()
        current.value =
            current.value.copy(
                items = items.toList(),
                initialized = initialized,
                selectedItems = emptyList(),
            )
    }

    fun updateDirectory(items: List<FileItem>) {
        cancelSearch()
        cancelSort()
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
        cancelSearch()
        cancelSort()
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

    private fun filterVisible(
        sorted: List<FileItem>,
        query: String?,
        cancellationCheck: () -> Unit,
    ): List<FileItem> =
        if (query == null || query.isEmpty()) {
            ArrayList(sorted)
        } else {
            DirectoryOrganizer
                .searchIndex(sorted, cancellationCheck = cancellationCheck)
                .filter(query, cancellationCheck)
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
