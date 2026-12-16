package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class TasksViewModel(
    private val repository: DataRepository,
    private val scheduler: TriggerScheduler? = null,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val tasks: List<Task> = emptyList(),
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
                current.value = UiState(loading = false, tasks = tasks, revision = ++revision)
            }
    }

    fun copyTask(task: Task) {
        viewModelScope.launch {
            val created = repository.createTask(task.duplicate(newId = 0), withId = false)
            current.update { state ->
                state.copy(tasks = state.tasks + created, revision = ++revision)
            }
        }
    }

    fun deleteTask(task: Task) {
        viewModelScope.launch {
            repository.deleteTask(task.id)
            repository
                .allTriggers()
                .filter { it.triggerTarget == task.id }
                .forEach { trigger ->
                    if (trigger.isEnabled) {
                        repository.updateTrigger(
                            trigger.duplicate().apply { isEnabled = false },
                        )
                    }
                    scheduler?.cancelTrigger(trigger.id)
                }
            current.update { state ->
                state.copy(
                    tasks = state.tasks.filterNot { it.id == task.id },
                    revision = ++revision,
                )
            }
        }
    }

    companion object {
        fun factory(
            repository: DataRepository,
            scheduler: TriggerScheduler? = null,
        ) = object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TasksViewModel(repository, scheduler) as T
            }
        }
    }
}
