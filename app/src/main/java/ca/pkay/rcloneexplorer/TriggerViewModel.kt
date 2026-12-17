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

    suspend fun queueSingleTrigger(trigger: Trigger)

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
                val taskIds = tasks.map { it.id }.toSet()
                val reconciled =
                    if (!hasTasks) {
                        triggers.map { trigger ->
                            scheduler.cancelTrigger(trigger.id)
                            if (trigger.isEnabled) {
                                val disabled =
                                    trigger.duplicate().apply { isEnabled = false }
                                repository.updateTrigger(disabled)
                                disabled
                            } else {
                                trigger
                            }
                        }
                    } else {
                        triggers.map { trigger ->
                            if (trigger.triggerTarget in taskIds) {
                                trigger
                            } else {
                                scheduler.cancelTrigger(trigger.id)
                                if (trigger.isEnabled) {
                                    val disabled =
                                        trigger.duplicate().apply { isEnabled = false }
                                    repository.updateTrigger(disabled)
                                    disabled
                                } else {
                                    trigger
                                }
                            }
                        }
                    }
                current.value =
                    UiState(
                        loading = false,
                        hasTasks = hasTasks,
                        triggers = reconciled,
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
            if (enabled && repository.getTask(trigger.triggerTarget) == null) {
                // Orphan triggers need an explicit replacement target before they
                // can be enabled again.
                val disabled = trigger.duplicate().also { it.isEnabled = false }
                repository.updateTrigger(disabled)
                scheduler.cancelTrigger(disabled.id)
                replaceTrigger(disabled)
                return@launch
            }
            val updated = trigger.duplicate().also { it.isEnabled = enabled }
            repository.updateTrigger(updated)
            if (enabled) {
                scheduler.queueTrigger()
            } else {
                scheduler.cancelTrigger(updated.id)
            }
            replaceTrigger(updated)
        }
    }

    fun copyTrigger(trigger: Trigger) {
        viewModelScope.launch {
            val copy =
                trigger.duplicate(newId = 0).apply {
                    isEnabled =
                        trigger.isEnabled && repository.getTask(trigger.triggerTarget) != null
                }
            val created = repository.createTrigger(copy, withId = false)
            if (created.isEnabled) {
                scheduler.queueSingleTrigger(created)
            }
            current.update { state ->
                state.copy(triggers = state.triggers + created, revision = ++revision)
            }
        }
    }

    private fun replaceTrigger(updated: Trigger) {
        current.update { state ->
            state.copy(
                triggers = state.triggers.map { if (it.id == updated.id) updated else it },
                revision = ++revision,
            )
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
