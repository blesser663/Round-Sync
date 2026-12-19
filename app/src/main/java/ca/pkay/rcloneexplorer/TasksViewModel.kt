package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun filterTasksByRemote(
    tasks: List<Task>,
    remoteId: String?,
): List<Task> = if (remoteId == null) tasks else tasks.filter { it.remoteId == remoteId }

class TasksViewModel(
    private val repository: DataRepository,
    private val scheduler: TriggerScheduler? = null,
    private val loadRemotes: suspend () -> List<RemoteItem> = { emptyList() },
    initialRemoteFilterId: String? = null,
) : ViewModel() {
    constructor(
        repository: DataRepository,
        scheduler: TriggerScheduler?,
        remoteRepository: RemoteRepository,
        initialRemoteFilterId: String? = null,
    ) : this(
        repository = repository,
        scheduler = scheduler,
        loadRemotes = { remoteRepository.refresh() },
        initialRemoteFilterId = initialRemoteFilterId,
    )

    data class UiState(
        val loading: Boolean = true,
        val tasks: List<Task> = emptyList(),
        val revision: Long = 0,
        val remotes: List<RemoteItem> = emptyList(),
        val remoteFilterId: String? = null,
    ) {
        val filteredTasks: List<Task>
            get() = filterTasksByRemote(tasks, remoteFilterId)

        val selectedRemote: RemoteItem?
            get() = remoteFilterId?.let { id -> remotes.firstOrNull { it.name == id } }

        val selectedRemoteId: String?
            get() = remoteFilterId

        val hasRemoteFilter: Boolean
            get() = remoteFilterId != null
    }

    private val current =
        MutableStateFlow(
            UiState(remoteFilterId = initialRemoteFilterId?.takeIf { it.isNotBlank() }),
        )
    val state = current.asStateFlow()
    private var refreshJob: Job? = null
    private var revision = 0L

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                val tasks = repository.allTasks()
                val previous = current.value
                val filterId = resolveRemoteFilter(previous.remoteFilterId, tasks)
                current.value =
                    UiState(
                        loading = false,
                        tasks = tasks,
                        revision = ++revision,
                        remotes = previous.remotes,
                        remoteFilterId = filterId,
                    )
                val remotes =
                    try {
                        loadRemotes()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                if (remotes.isNotEmpty()) {
                    current.update { state -> state.copy(remotes = remotes) }
                }
            }
    }

    fun setRemoteFilter(remoteId: String?) {
        val normalized = remoteId?.takeIf { it.isNotBlank() }
        current.update { state ->
            state.copy(remoteFilterId = normalized, revision = ++revision)
        }
    }

    fun clearRemoteFilter() {
        setRemoteFilter(null)
    }

    fun copyTask(task: Task) {
        viewModelScope.launch {
            val created = repository.createTask(task.duplicate(newId = 0), withId = false)
            current.update { state ->
                val tasks = state.tasks + created
                state.copy(
                    tasks = tasks,
                    revision = ++revision,
                    remoteFilterId = resolveRemoteFilter(state.remoteFilterId, tasks),
                )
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
                val tasks = state.tasks.filterNot { it.id == task.id }
                state.copy(
                    tasks = tasks,
                    revision = ++revision,
                    remoteFilterId = resolveRemoteFilter(state.remoteFilterId, tasks),
                )
            }
        }
    }

    private fun resolveRemoteFilter(
        filterId: String?,
        tasks: List<Task>,
    ): String? = filterId?.takeIf { id -> tasks.any { it.remoteId == id } }

    companion object {
        fun factory(
            repository: DataRepository,
            scheduler: TriggerScheduler? = null,
            loadRemotes: suspend () -> List<RemoteItem> = { emptyList() },
            initialRemoteFilterId: String? = null,
        ) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TasksViewModel(
                    repository = repository,
                    scheduler = scheduler,
                    loadRemotes = loadRemotes,
                    initialRemoteFilterId = initialRemoteFilterId,
                ) as T
            }
        }

        fun factory(
            repository: DataRepository,
            scheduler: TriggerScheduler?,
            remoteRepository: RemoteRepository,
            initialRemoteFilterId: String? = null,
        ) = factory(
            repository = repository,
            scheduler = scheduler,
            loadRemotes = { remoteRepository.refresh() },
            initialRemoteFilterId = initialRemoteFilterId,
        )
    }
}
