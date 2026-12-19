package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext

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
) {
    fun onSearchQueryChanged(query: String) {
        selection.clearDeferred()
        val snapshot = state.current()
        state.set(snapshot.copy(searchString = query))
        scheduleSearch(query = query, expectedQuery = query)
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
                    ExplorerLogic.filterForSearch(content, query)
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
    ) {
        jobs.cancelSearch()
        val snapshot = state.current()
        val path = snapshot.currentPath
        jobs.launchSearch(scope) search@{ generation ->
            var source = store.contentCopy
            var shown = state.current().items
            while (true) {
                val revision = store.revision
                val next =
                    withContext(sortDispatcher) {
                        ExplorerLogic.nextSearchContent(source, shown, query)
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
}
