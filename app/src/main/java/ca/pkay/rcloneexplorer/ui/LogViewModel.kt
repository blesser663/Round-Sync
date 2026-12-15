package ca.pkay.rcloneexplorer.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class LogViewModel(
    private val loadEntries: () -> List<LogEntryUi>,
) : ViewModel() {
    data class UiState(
        val entries: List<LogEntryUi> = emptyList(),
    )

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    fun refresh() {
        current.value = UiState(entries = loadEntries())
    }

    companion object {
        fun factory(loadEntries: () -> List<LogEntryUi>): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = LogViewModel(loadEntries) as T
            }
    }
}
