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

    /**
     * Cancels work left behind by a trigger that was detached from a deleted
     * task, unless it has since been retargeted to a valid task and re-enabled.
     */
    suspend fun cancelTriggerIfStillDetached(triggerId: Long) {
        cancelTrigger(triggerId)
    }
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
                val snapshot = repository.triggerListSnapshot()
                val tasks = snapshot.tasks
                val hasTasks = tasks.isNotEmpty()
                val taskIds = tasks.map { it.id }.toSet()
                val reconciled =
                    snapshot.triggers.mapNotNull { trigger ->
                        reconcileTrigger(trigger, hasTasks, taskIds)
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

    private suspend fun reconcileTrigger(
        trigger: Trigger,
        hasTasks: Boolean,
        taskIds: Set<Long>,
    ): Trigger? {
        val validInSnapshot = hasTasks && trigger.triggerTarget in taskIds
        val latest = if (validInSnapshot) null else repository.getTrigger(trigger.id)
        val result =
            when {
                validInSnapshot -> trigger
                latest == null -> null
                !latest.sameEditableConfiguration(trigger) -> latest
                repository.getTask(latest.triggerTarget) != null -> latest
                latest.isEnabled -> reconcileEnabledOrphan(trigger, latest)
                else -> cancelIfStillOrphan(trigger, latest)
            }
        return result
    }

    private suspend fun reconcileEnabledOrphan(
        trigger: Trigger,
        latest: Trigger,
    ): Trigger? {
        val affected = repository.setTriggerEnabledIfUnchanged(latest, false)
        return repository.getTrigger(latest.id)?.let { committed ->
            if (affected == 0) committed else cancelIfStillOrphan(trigger, committed)
        }
    }

    private suspend fun cancelIfStillOrphan(
        trigger: Trigger,
        candidate: Trigger,
    ): Trigger? {
        val verified = repository.getTrigger(candidate.id) ?: return null
        val stillOrphan =
            verified.sameEditableConfiguration(trigger) &&
                repository.getTask(verified.triggerTarget) == null
        if (stillOrphan) {
            scheduler.cancelTrigger(verified.id)
        }
        return verified
    }

    fun setTriggerEnabled(
        trigger: Trigger,
        enabled: Boolean,
    ) {
        viewModelScope.launch {
            val affected = repository.setTriggerEnabled(trigger.id, enabled)
            val committed = repository.getTrigger(trigger.id)
            if (affected == 0 || committed == null) {
                if (committed == null) {
                    current.update { state ->
                        state.copy(
                            triggers = state.triggers.filterNot { it.id == trigger.id },
                            revision = ++revision,
                        )
                    }
                }
                return@launch
            }
            if (committed.isEnabled) {
                scheduler.queueTrigger()
            } else {
                scheduler.cancelTrigger(committed.id)
            }
            replaceTrigger(committed)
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
                val exists = state.triggers.any { it.id == created.id }
                val triggers =
                    if (exists) {
                        state.triggers.map { if (it.id == created.id) created else it }
                    } else {
                        state.triggers + created
                    }
                state.copy(triggers = triggers, revision = ++revision)
            }
        }
    }

    private fun replaceTrigger(updated: Trigger) {
        current.update { state ->
            val exists = state.triggers.any { it.id == updated.id }
            val triggers =
                if (exists) {
                    state.triggers.map { if (it.id == updated.id) updated else it }
                } else {
                    state.triggers + updated
                }
            state.copy(
                triggers = triggers,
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

private fun Trigger.sameEditableConfiguration(other: Trigger): Boolean =
    title == other.title &&
        triggerTarget == other.triggerTarget &&
        time == other.time &&
        type == other.type &&
        getWeekdays() == other.getWeekdays()
