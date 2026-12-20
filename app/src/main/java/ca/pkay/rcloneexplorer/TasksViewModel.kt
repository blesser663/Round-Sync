package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun filterTasksByRemote(
    tasks: List<Task>,
    remoteId: String?,
): List<Task> = if (remoteId == null) tasks else tasks.filter { it.remoteId == remoteId }

private fun deduplicateTasksById(tasks: List<Task>): List<Task> {
    val byId = LinkedHashMap<Long, Task>(tasks.size)
    for (task in tasks) {
        byId[task.id] = task
    }
    return byId.values.toList()
}

private fun upsertTaskById(
    tasks: List<Task>,
    task: Task,
): List<Task> {
    val replaced = tasks.map { existing -> if (existing.id == task.id) task else existing }
    return deduplicateTasksById(if (tasks.any { it.id == task.id }) replaced else tasks + task)
}

class TasksViewModel(
    private val repository: DataRepository,
    private val scheduler: TriggerScheduler? = null,
    private val loadRemotes: suspend () -> List<RemoteItem> = { emptyList() },
    initialRemoteFilterId: String? = null,
) : ViewModel() {
    internal constructor(
        repository: DataRepository,
        scheduler: TriggerScheduler?,
        remoteRepository: RemoteRepository,
        initialRemoteFilterId: String? = null,
    ) : this(
        repository = repository,
        scheduler = scheduler,
        loadRemotes = {
            withContext(Dispatchers.IO) { remoteRepository.refresh() }
        },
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
    private var localTaskMutationVersion = 0L

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                var versionAtRead = localTaskMutationVersion
                var tasks = repository.allTasks()
                var rereads = 0
                while (localTaskMutationVersion != versionAtRead && rereads < MAX_REFRESH_REREADS) {
                    versionAtRead = localTaskMutationVersion
                    tasks = repository.allTasks()
                    rereads++
                }
                ensureActive()
                current.update { state ->
                    state.copy(
                        loading = false,
                        tasks = deduplicateTasksById(tasks),
                        revision = state.revision + 1,
                    )
                }
                val remotes =
                    try {
                        loadRemotes()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                if (remotes != null) {
                    ensureActive()
                    // RemoteItem equality ignores display names. Publish alias-only edits too.
                    current.update { state -> state.copy(remotes = remotes, revision = state.revision + 1) }
                }
            }
    }

    fun setRemoteFilter(remoteId: String?) {
        val normalized = remoteId?.takeIf { it.isNotBlank() }
        current.update { state ->
            state.copy(remoteFilterId = normalized, revision = state.revision + 1)
        }
    }

    fun clearRemoteFilter() {
        setRemoteFilter(null)
    }

    fun copyTask(task: Task) {
        viewModelScope.launch {
            val created = repository.createTask(task.duplicate(newId = 0), withId = false)
            localTaskMutationVersion += 1
            current.update { state ->
                state.copy(
                    tasks = upsertTaskById(state.tasks, created),
                    revision = state.revision + 1,
                )
            }
        }
    }

    fun deleteTask(task: Task) {
        viewModelScope.launch {
            repository.deleteTask(task.id)
            localTaskMutationVersion += 1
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
                val tasks = deduplicateTasksById(state.tasks).filterNot { it.id == task.id }
                state.copy(
                    tasks = tasks,
                    revision = state.revision + 1,
                )
            }
        }
    }

    companion object {
        private const val MAX_REFRESH_REREADS = 3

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

        internal fun factory(
            repository: DataRepository,
            scheduler: TriggerScheduler?,
            remoteRepository: RemoteRepository,
            initialRemoteFilterId: String? = null,
        ) = factory(
            repository = repository,
            scheduler = scheduler,
            loadRemotes = {
                withContext(Dispatchers.IO) { remoteRepository.refresh() }
            },
            initialRemoteFilterId = initialRemoteFilterId,
        )
    }
}
