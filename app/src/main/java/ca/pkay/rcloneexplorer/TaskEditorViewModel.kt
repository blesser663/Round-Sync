package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TaskEditorViewModel(
    private val repository: DataRepository,
    private val taskId: Long,
    private val loadRemotes: suspend () -> List<RemoteItem>,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val saving: Boolean = false,
        val existingTask: Boolean = false,
        val remotes: List<RemoteItem> = emptyList(),
        val tasks: List<Task> = emptyList(),
        val filters: List<Filter> = emptyList(),
        val title: String = "",
        val remoteId: String = "",
        val remotePath: String = "",
        val localPath: String = "",
        val direction: Int = 1,
        val md5sum: Boolean = false,
        val wifiOnly: Boolean = false,
        val deleteExcluded: Boolean = false,
        val filterId: Long? = null,
        val onFailFollowup: Long = -1L,
        val onSuccessFollowup: Long = -1L,
    )

    sealed interface Effect {
        data object NotFound : Effect

        data class ValidationError(
            val messageRes: Int,
        ) : Effect

        data object Finished : Effect
    }

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()

    private val effectsChannel = Channel<Effect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()

    private var remotePathHolder = ""
    private var loadedRemoteId = ""

    init {
        viewModelScope.launch {
            val remotes = loadRemotes()
            val tasks = repository.allTasks()
            val filters = repository.allFilters()
            val existing = tasks.firstOrNull { it.id == taskId && taskId != 0L }
            if (taskId != 0L && existing == null) {
                current.value = UiState(loading = false)
                effectsChannel.send(Effect.NotFound)
                return@launch
            }
            val remoteNames = remotes.map { it.name }
            val selectedRemote =
                existing?.remoteId?.takeIf { it in remoteNames }
                    ?: remotes.firstOrNull()?.name.orEmpty()
            val taskIds = tasks.map { it.id }.toSet()
            remotePathHolder = existing?.remotePath.orEmpty()
            loadedRemoteId = existing?.remoteId.orEmpty()
            current.value =
                UiState(
                    loading = false,
                    existingTask = existing != null,
                    remotes = remotes,
                    tasks = tasks,
                    filters = filters,
                    title = existing?.title.orEmpty(),
                    remoteId = selectedRemote,
                    remotePath =
                        if (existing != null && selectedRemote == existing.remoteId) {
                            existing.remotePath
                        } else {
                            ""
                        },
                    localPath = existing?.localPath.orEmpty(),
                    direction = existing?.direction?.takeIf { it in 1..6 } ?: 1,
                    md5sum = existing?.md5sum ?: false,
                    wifiOnly = existing?.wifionly ?: false,
                    deleteExcluded = existing?.deleteExcluded ?: false,
                    filterId =
                        existing?.filterId?.takeIf { id ->
                            filters.any { it.id == id }
                        },
                    onFailFollowup =
                        existing?.onFailFollowup?.takeIf { it == -1L || it in taskIds }
                            ?: -1L,
                    onSuccessFollowup =
                        existing?.onSuccessFollowup?.takeIf { it == -1L || it in taskIds }
                            ?: -1L,
                )
        }
    }

    fun setTitle(value: String) {
        current.value = current.value.copy(title = value)
    }

    fun onRemoteSelected(remoteId: String) {
        val state = current.value
        val keepPath = state.existingTask && remoteId == loadedRemoteId
        val path = if (keepPath) remotePathHolder else ""
        current.value = state.copy(remoteId = remoteId, remotePath = path)
    }

    fun setRemotePath(value: String) {
        remotePathHolder = value
        current.value = current.value.copy(remotePath = value)
    }

    fun setLocalPath(value: String) {
        current.value = current.value.copy(localPath = value)
    }

    fun setDirection(value: Int) {
        if (value !in 1..6) return
        current.value = current.value.copy(direction = value)
    }

    fun setMd5sum(value: Boolean) {
        current.value = current.value.copy(md5sum = value)
    }

    fun setWifiOnly(value: Boolean) {
        current.value = current.value.copy(wifiOnly = value)
    }

    fun setDeleteExcluded(value: Boolean) {
        current.value = current.value.copy(deleteExcluded = value)
    }

    fun setFilterId(value: Long?) {
        val state = current.value
        current.value =
            state.copy(
                filterId = value?.takeIf { id -> state.filters.any { it.id == id } },
            )
    }

    fun setOnFailFollowup(value: Long) {
        current.value = current.value.copy(onFailFollowup = value)
    }

    fun setOnSuccessFollowup(value: Long) {
        current.value = current.value.copy(onSuccessFollowup = value)
    }

    fun refreshFilters(selectFilterId: Long? = null) {
        viewModelScope.launch {
            val filters = repository.allFilters()
            val state = current.value
            val selected =
                selectFilterId?.takeIf { id -> filters.any { it.id == id } }
                    ?: state.filterId?.takeIf { id -> filters.any { it.id == id } }
            current.value = state.copy(filters = filters, filterId = selected)
        }
    }

    fun onFilterSelectedFromEditor(filterId: Long) {
        refreshFilters(selectFilterId = filterId)
    }

    fun deleteFilter(filterId: Long) {
        viewModelScope.launch {
            repository.deleteFilter(filterId)
            val filters = repository.allFilters()
            val state = current.value
            current.value =
                state.copy(
                    filters = filters,
                    filterId =
                        state.filterId?.takeIf { id ->
                            id != filterId && filters.any { it.id == id }
                        },
                )
        }
    }

    fun save() {
        val state = current.value
        if (state.loading || state.saving) return
        if (state.remotes.isEmpty()) return
        if (state.localPath.isEmpty()) {
            viewModelScope.launch {
                effectsChannel.send(
                    Effect.ValidationError(R.string.task_data_validation_error_no_local_path),
                )
            }
            return
        }
        if (state.remotePath.isEmpty()) {
            viewModelScope.launch {
                effectsChannel.send(
                    Effect.ValidationError(R.string.task_data_validation_error_no_remote_path),
                )
            }
            return
        }
        current.value = state.copy(saving = true)
        viewModelScope.launch {
            val task =
                Task(if (state.existingTask) taskId else 0L).apply {
                    title = state.title
                    remoteId = state.remoteId
                    remoteType =
                        state.remotes.firstOrNull { it.name == state.remoteId }?.type ?: 0
                    remotePath = state.remotePath
                    localPath = state.localPath
                    direction = state.direction
                    md5sum = state.md5sum
                    wifionly = state.wifiOnly
                    deleteExcluded = state.deleteExcluded
                    filterId = state.filterId
                    onFailFollowup = state.onFailFollowup
                    onSuccessFollowup = state.onSuccessFollowup
                }
            if (state.existingTask) {
                repository.updateTask(task)
            } else {
                repository.createTask(task)
            }
            current.value = current.value.copy(saving = false)
            effectsChannel.send(Effect.Finished)
        }
    }

    companion object {
        fun factory(
            repository: DataRepository,
            remoteRepository: RemoteRepository,
            taskId: Long,
        ) = object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TaskEditorViewModel(
                    repository = repository,
                    taskId = taskId,
                    loadRemotes = {
                        withContext(Dispatchers.IO) { remoteRepository.refresh() }
                    },
                ) as T
            }
        }
    }
}
