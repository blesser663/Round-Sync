package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class FilterViewModel(
    private val repository: DataRepository,
    private val filterId: Long,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val title: String = "",
        val entries: List<FilterEntry> = emptyList(),
        val saving: Boolean = false,
    )

    sealed interface Effect {
        data class Saved(
            val filterId: Long,
        ) : Effect

        data object NotFound : Effect

        data object ValidationError : Effect

        data object SaveFailed : Effect
    }

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<Effect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var existingFilter: Filter? = null

    init {
        viewModelScope.launch {
            if (filterId != 0L) {
                val loaded = repository.getFilter(filterId)
                if (loaded == null) {
                    current.value = UiState(loading = false)
                    effectsChannel.send(Effect.NotFound)
                    return@launch
                }
                existingFilter = loaded
                current.value =
                    UiState(
                        loading = false,
                        title = loaded.title,
                        entries = loaded.getFilters(),
                    )
            } else {
                current.value = UiState(loading = false)
            }
        }
    }

    fun setTitle(title: String) {
        current.value = current.value.copy(title = title)
    }

    fun addEntry() {
        current.value =
            current.value.copy(
                entries = current.value.entries + FilterEntry(FilterEntry.FILTER_EXCLUDE, ""),
            )
    }

    fun updateEntry(
        index: Int,
        filterType: Int,
        filter: String,
    ) {
        val state = current.value
        if (index !in state.entries.indices) return
        val updated = state.entries.toMutableList()
        updated[index] = FilterEntry(filterType, filter)
        current.value = state.copy(entries = updated)
    }

    fun removeEntry(index: Int) {
        val state = current.value
        if (index !in state.entries.indices) return
        current.value =
            state.copy(
                entries = state.entries.filterIndexed { entryIndex, _ -> entryIndex != index },
            )
    }

    fun save() {
        val state = current.value
        if (state.loading || state.saving) return
        if (state.title.isBlank()) {
            viewModelScope.launch { effectsChannel.send(Effect.ValidationError) }
            return
        }
        current.value = state.copy(saving = true)
        viewModelScope.launch {
            try {
                val filter =
                    Filter(existingFilter?.id ?: 0L).also {
                        it.title = state.title
                        it.setFilters(state.entries)
                    }
                val saved =
                    if (existingFilter == null) {
                        repository.createFilter(filter)
                    } else {
                        val updated = repository.updateFilter(filter)
                        if (updated == 0) {
                            current.value = current.value.copy(saving = false)
                            effectsChannel.send(Effect.SaveFailed)
                            return@launch
                        }
                        filter
                    }
                current.value = current.value.copy(saving = false)
                effectsChannel.send(Effect.Saved(saved.id))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                current.value = current.value.copy(saving = false)
                effectsChannel.send(Effect.SaveFailed)
            }
        }
    }

    companion object {
        fun factory(
            repository: DataRepository,
            filterId: Long,
        ) = object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return FilterViewModel(repository, filterId) as T
            }
        }
    }
}
