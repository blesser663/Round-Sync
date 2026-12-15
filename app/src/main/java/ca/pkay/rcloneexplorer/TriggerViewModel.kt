package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

interface TriggerScheduler {
    suspend fun queueTrigger()

    fun cancelTrigger(triggerId: Long)
}

class TriggerViewModel(
    private val repository: DataRepository,
    private val scheduler: TriggerScheduler,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val hasTasks: Boolean = false,
        val triggers: List<Trigger> = emptyList(),
        val taskTitles: Map<Long, String> = emptyMap(),
        val revision: Long = 0,
    )

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()
    private var refreshJob: Job? = null
    private var revision = 0L

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                val tasks = repository.allTasks()
                val triggers = repository.allTriggers()
                val hasTasks = tasks.isNotEmpty()
                if (!hasTasks) triggers.forEach { scheduler.cancelTrigger(it.id) }
                current.value =
                    UiState(
                        loading = false,
                        hasTasks = hasTasks,
                        triggers = triggers,
                        taskTitles = tasks.associate { it.id to it.title },
                        revision = ++revision,
                    )
            }
    }

    fun setTriggerEnabled(
        trigger: Trigger,
        enabled: Boolean,
    ) {
        viewModelScope.launch {
            val updated = trigger.duplicate().also { it.isEnabled = enabled }
            repository.updateTrigger(updated)
            if (enabled) {
                scheduler.queueTrigger()
            } else {
                scheduler.cancelTrigger(updated.id)
            }
            current.update { state ->
                state.copy(
                    triggers = state.triggers.map { if (it.id == updated.id) updated else it },
                    revision = ++revision,
                )
            }
        }
    }

    fun copyTrigger(trigger: Trigger) {
        viewModelScope.launch {
            val created = repository.createTrigger(trigger.duplicate(newId = 0), withId = false)
            current.update { state ->
                state.copy(triggers = state.triggers + created, revision = ++revision)
            }
        }
    }

    fun deleteTrigger(trigger: Trigger) {
        viewModelScope.launch {
            // Remove the row first so a finishing worker cannot reschedule it after
            // cancellation; any work queued before the cancel is removed by the cancel.
            repository.deleteTrigger(trigger.id)
            scheduler.cancelTrigger(trigger.id)
            current.update { state ->
                state.copy(
                    triggers = state.triggers.filterNot { it.id == trigger.id },
                    revision = ++revision,
                )
            }
        }
    }

    companion object {
        fun factory(
            repository: DataRepository,
            scheduler: TriggerScheduler,
        ) = object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TriggerViewModel(repository, scheduler) as T
            }
        }
    }
}
