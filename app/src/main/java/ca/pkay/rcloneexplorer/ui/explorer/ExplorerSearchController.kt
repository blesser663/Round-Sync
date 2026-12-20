package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

/** Owns explorer search mode/query transitions and off-main filtering. */
@Suppress("LongParameterList")
internal class ExplorerSearchController(
    private val scope: CoroutineScope,
    private val sortDispatcher: CoroutineDispatcher,
    private val store: ExplorerDirectoryStore,
    private val jobs: ExplorerContentJobs,
    private val selection: ExplorerSelectionController,
    private val state: ExplorerStateStore,
    private val effects: ExplorerEffectDispatcher,
    private val searchDebounceMillis: Long = DEFAULT_SEARCH_DEBOUNCE_MILLIS,
) {
    private val indexLock = Any()
    private var indexedRevision = -1L
    private var searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null

    fun onSearchQueryChanged(query: String) {
        selection.clearDeferred()
        val snapshot = state.current()
        state.set(snapshot.copy(searchString = query))
        scheduleSearch(query = query, expectedQuery = query, debounce = query.isNotEmpty())
    }

    fun onSearchClearClicked(queryEmpty: Boolean) {
        if (queryEmpty) {
            toggleSearch(queryEmpty = true)
            return
        }
        onSearchQueryChanged("")
        effects.send(ExplorerEffect.SetSearchQuery(""))
        effects.send(ExplorerEffect.HideSearchKeyboard)
    }

    fun toggleSearch(queryEmpty: Boolean) {
        val snapshot = state.current()
        if (snapshot.searchMode) {
            val exited = exitSearchState(snapshot)
            state.set(exited)
            effects.send(ExplorerEffect.HideSearch)
            if (!queryEmpty) {
                effects.send(ExplorerEffect.SetSearchQuery(""))
            }
        } else {
            state.set(snapshot.copy(searchMode = true))
            effects.send(ExplorerEffect.ShowSearch)
        }
    }

    fun emitExitSearchEffects(queryEmpty: Boolean) {
        effects.send(ExplorerEffect.HideSearch)
        if (!queryEmpty) {
            effects.send(ExplorerEffect.SetSearchQuery(""))
        }
    }

    fun exitSearchState(snapshot: ExplorerUiState): ExplorerUiState {
        jobs.cancelSearch()
        selection.clearDeferred()
        val content = store.contentCopy
        val changed = snapshot.items != content
        return snapshot.copy(
            searchMode = false,
            searchString = "",
            items = content,
            initialized = snapshot.initialized || content.isNotEmpty(),
            selectedItems = if (changed) emptyList() else snapshot.selectedItems,
        )
    }

    fun scheduleRestoredSearch(
        path: String,
        content: List<FileItem>,
        query: String,
    ) {
        jobs.cancelSearch()
        jobs.launchSearch(scope) search@{ generation ->
            val visible =
                withContext(sortDispatcher) {
                    val context = coroutineContext
                    val check = { context.ensureActive() }
                    check()
                    val index = DirectoryOrganizer.searchIndex(content, cancellationCheck = check)
                    ExplorerLogic.filterForSearch(content, query, index, check)
                }
            if (generation != jobs.searchGeneration) return@search
            val latest = state.current()
            if (latest.currentPath != path) return@search
            if (!latest.searchMode || latest.searchString != query) return@search
            val selected =
                selection.consumeDeferredSelection(visible)
                    ?: selection.filterSelectionByIdentity(latest.selectedItems, visible)
            state.set(
                latest.copy(
                    items = visible,
                    initialized = true,
                    selectedItems = selected,
                ),
            )
        }
    }

    fun resumeRestoredSearchAfterSilentFailure(snapshot: ExplorerUiState) {
        val query = snapshot.searchString
        if (snapshot.initialized || !snapshot.searchMode || query.isNullOrEmpty()) return
        val content = store.contentCopy
        if (content.isEmpty()) return
        scheduleRestoredSearch(
            path = snapshot.currentPath,
            content = content,
            query = query,
        )
    }

    private fun scheduleSearch(
        query: String,
        expectedQuery: String,
        debounce: Boolean,
    ) {
        jobs.cancelSearch()
        val snapshot = state.current()
        val path = snapshot.currentPath
        jobs.launchSearch(scope) search@{ generation ->
            if (debounce && searchDebounceMillis > 0L) {
                withContext(sortDispatcher) {
                    delay(searchDebounceMillis)
                }
            }
            var source = store.contentCopy
            var shown = state.current().items
            while (true) {
                val revision = store.revision
                val next =
                    withContext(sortDispatcher) {
                        val context = coroutineContext
                        val check = { context.ensureActive() }
                        check()
                        val index = searchIndexFor(source, revision, check)
                        ExplorerLogic.nextSearchContent(source, shown, query, index, check)
                    }
                if (generation != jobs.searchGeneration) return@search
                val latest = state.current()
                if (latest.currentPath != path) return@search
                if (latest.searchString != expectedQuery) return@search
                if (store.revision != revision) {
                    source = store.contentCopy
                    shown = latest.items
                    continue
                }
                if (next != null) {
                    state.set(
                        latest.copy(
                            items = next,
                            initialized = latest.initialized || source.isNotEmpty(),
                            selectedItems = emptyList(),
                        ),
                    )
                } else if (!latest.initialized && source.isNotEmpty()) {
                    state.set(latest.copy(initialized = true))
                }
                return@search
            }
        }
    }

    private fun searchIndexFor(
        source: List<FileItem>,
        revision: Long,
        cancellationCheck: () -> Unit,
    ): DirectoryOrganizer.SearchKeyIndex<FileItem> {
        synchronized(indexLock) {
            val locale = Locale.getDefault()
            reusableIndex(source, revision, locale)?.let { return it }
            val built = DirectoryOrganizer.searchIndex(source, locale, cancellationCheck)
            searchIndex = built
            indexedRevision = revision
            return built
        }
    }

    private fun reusableIndex(
        source: List<FileItem>,
        revision: Long,
        locale: Locale,
    ): DirectoryOrganizer.SearchKeyIndex<FileItem>? {
        val cached = searchIndex ?: return null
        val matchesCurrent =
            indexedRevision == revision &&
                cached.locale == locale &&
                cached.items === source
        return cached.takeIf { matchesCurrent }
    }

    companion object {
        const val DEFAULT_SEARCH_DEBOUNCE_MILLIS = 180L
    }
}
