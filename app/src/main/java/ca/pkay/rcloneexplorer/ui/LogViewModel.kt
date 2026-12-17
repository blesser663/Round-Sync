package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LogViewModel(
    private val loadEntries: suspend () -> List<LogEntryUi>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    data class UiState(
        val entries: List<LogEntryUi> = emptyList(),
        val loading: Boolean = true,
        val loadFailed: Boolean = false,
    ) {
        val showLoading: Boolean
            get() = loading && entries.isEmpty()

        val showEmpty: Boolean
            get() = !loading && !loadFailed && entries.isEmpty()

        val showError: Boolean
            get() = !loading && loadFailed && entries.isEmpty()
    }

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()
    private var refreshJob: Job? = null

    @Suppress("TooGenericExceptionCaught")
    fun refresh() {
        refreshJob?.cancel()
        current.value = current.value.copy(loading = true, loadFailed = false)
        refreshJob =
            viewModelScope.launch {
                try {
                    val entries = withContext(ioDispatcher) { loadEntries() }
                    current.value = UiState(entries = entries, loading = false, loadFailed = false)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    FLog.e(TAG, "Unable to load log entries", error)
                    current.value = current.value.copy(loading = false, loadFailed = true)
                }
            }
    }

    companion object {
        private const val TAG = "LogViewModel"

        fun factory(loadEntries: suspend () -> List<LogEntryUi>): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = LogViewModel(loadEntries) as T
            }
    }
}
