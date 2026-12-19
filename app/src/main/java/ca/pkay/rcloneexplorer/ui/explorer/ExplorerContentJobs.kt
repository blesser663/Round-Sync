package ca.pkay.rcloneexplorer.ui.explorer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Owns the navigation, search and sort jobs plus their generation counters.
 * Cancelling a job advances its generation so late results are discarded.
 */
internal class ExplorerContentJobs {
    private var navigationJob: Job? = null
    var navigationGeneration: Long = 0L
        private set

    private var searchJob: Job? = null
    var searchGeneration: Long = 0L
        private set

    val hasActiveSearch: Boolean
        get() = searchJob?.isActive == true

    private var sortJob: Job? = null
    var sortGeneration: Long = 0L
        private set

    fun launchNavigation(
        scope: CoroutineScope,
        block: suspend (generation: Long) -> Unit,
    ) {
        val generation = navigationGeneration
        navigationJob = scope.launch { block(generation) }
    }

    fun launchSearch(
        scope: CoroutineScope,
        block: suspend (generation: Long) -> Unit,
    ) {
        val generation = searchGeneration
        searchJob = scope.launch { block(generation) }
    }

    fun launchSort(
        scope: CoroutineScope,
        block: suspend (generation: Long) -> Unit,
    ) {
        val generation = sortGeneration
        sortJob = scope.launch { block(generation) }
    }

    fun cancelNavigation() {
        navigationJob?.cancel()
        navigationJob = null
        navigationGeneration++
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

    fun cancelAll() {
        cancelNavigation()
        cancelSearch()
        cancelSort()
    }
}
