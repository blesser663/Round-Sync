@file:Suppress("SwallowedException", "TooGenericExceptionCaught")

package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.sync.TaskSyncIdentity
import ca.pkay.rcloneexplorer.sync.hasFollowupCycle
import ca.pkay.rcloneexplorer.sync.syncIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("TooManyFunctions")
class TaskEditorViewModel(
    private val repository: DataRepository,
    private val taskId: Long,
    private val loadRemotes: suspend () -> List<RemoteItem>,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val saving: Boolean = false,
        val existingTask: Boolean = false,
        val currentTaskId: Long = 0L,
        val remotes: List<RemoteItem> = emptyList(),
        val tasks: List<Task> = emptyList(),
        val filters: List<Filter> = emptyList(),
        val title: String = "",
        val remoteId: String = "",
        val remotePath: String = "",
        val remoteRootMode: Boolean? = null,
        val localPath: String = "",
        val direction: Int = 1,
        val errorMessageRes: Int? = null,
        val validationMessageRes: Int? = null,
        val reloadRequired: Boolean = false,
        val md5sum: Boolean = false,
        val wifiOnly: Boolean = false,
        val deleteExcluded: Boolean = false,
        val filterId: Long? = null,
        val onFailFollowup: Long = -1L,
        val onSuccessFollowup: Long = -1L,
        val revision: Long = 0L,
    ) {
        internal val reloadMessageRes: Int
            get() =
                if (errorMessageRes == R.string.taskactivity_task_not_found) {
                    R.string.taskactivity_task_not_found
                } else {
                    R.string.agent3_task_edit_conflict_reload
                }
    }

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

    private val remotePaths = mutableMapOf<String, String>()
    private val remoteRootModes = mutableMapOf<String, Boolean?>()
    private val loadedFilterRules = mutableMapOf<Long, List<Pair<Int, String>>>()
    private var loadedRemoteId = ""
    private var loadedDirection: Int? = null
    private var loadedIdentity: TaskSyncIdentity? = null

    init {
        viewModelScope.launch { loadTask() }
    }

    private suspend fun loadTask() {
        try {
            val remotes = loadRemotes()
            val tasks = repository.allTasks()
            val filters = repository.allFilters()
            val existing = tasks.firstOrNull { it.id == taskId && taskId != 0L }
            if (taskId != 0L && existing == null) {
                current.value = UiState(loading = false)
                effectsChannel.send(Effect.NotFound)
                return
            }
            remotePaths.clear()
            remoteRootModes.clear()
            loadedFilterRules.clear()
            existing?.let { task ->
                if (task.remoteId.isNotEmpty()) {
                    remotePaths[task.remoteId] = task.remotePath
                    remoteRootModes[task.remoteId] = task.remoteRootMode
                }
            }
            filters.forEach { filter -> loadedFilterRules[filter.id] = filter.ruleSignature() }
            loadedRemoteId = existing?.remoteId.orEmpty()
            loadedDirection = existing?.direction
            loadedIdentity = existing?.syncIdentity()
            current.value = loadedEditorState(existing, remotes, tasks, filters)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportOperationFailure(current, effectsChannel)
        }
    }

    internal fun updateState(transform: (UiState) -> UiState) {
        val previous = current.value
        val next = transform(previous).copy(validationMessageRes = null)
        current.value = preserveConflict(previous, next)
    }

    fun onRemoteSelected(remoteId: String) {
        updateState { state ->
            state.copy(
                remoteId = remoteId,
                remotePath = remotePaths[remoteId].orEmpty(),
                remoteRootMode = remoteRootModes[remoteId],
            )
        }
    }

    fun setRemotePath(value: String) {
        val remoteId = current.value.remoteId
        remotePaths[remoteId] = value
        remoteRootModes[remoteId] = null
        updateState { state ->
            state.copy(remotePath = value, remoteRootMode = null)
        }
    }

    fun applyRemotePickerResult(
        remoteId: String,
        path: String,
        rootMode: Boolean? = null,
    ) {
        if (current.value.remoteId != remoteId) return
        remotePaths[remoteId] = path
        remoteRootModes[remoteId] = rootMode
        updateState { state ->
            if (state.remoteId == remoteId) {
                state.copy(remotePath = path, remoteRootMode = rootMode)
            } else {
                state
            }
        }
    }

    fun refreshFilters(selectFilterId: Long? = null) {
        viewModelScope.launch {
            try {
                val filters = repository.allFilters()
                val state = current.value
                val selected =
                    selectFilterId?.takeIf { id -> filters.any { it.id == id } }
                        ?: state.filterId?.takeIf { id -> filters.any { it.id == id } }
                current.value =
                    preserveConflict(
                        state,
                        state.copy(
                            filters = filters,
                            filterId = selected,
                            errorMessageRes = null,
                            revision = state.revision + 1,
                        ),
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportOperationFailure(current, effectsChannel)
            }
        }
    }

    fun deleteFilter(filterId: Long) {
        viewModelScope.launch {
            try {
                if (current.value.tasks.any { it.filterId == filterId }) {
                    effectsChannel.send(
                        Effect.ValidationError(R.string.agent3_task_edit_filter_in_use),
                    )
                    return@launch
                }
                val deleted = repository.deleteFilter(filterId)
                val filters = repository.allFilters()
                if (deleted == 0 && filters.any { it.id == filterId }) {
                    effectsChannel.send(
                        Effect.ValidationError(R.string.agent3_task_edit_filter_in_use),
                    )
                    return@launch
                }
                val state = current.value
                current.value =
                    preserveConflict(
                        state,
                        state.copy(
                            filters = filters,
                            filterId =
                                state.filterId?.takeIf { id ->
                                    id != filterId && filters.any { it.id == id }
                                },
                            errorMessageRes = null,
                            revision = state.revision + 1,
                        ),
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportOperationFailure(current, effectsChannel)
            }
        }
    }

    /**
     * Explicitly discards local edits and reloads the latest stored task after
     * a concurrent configuration change.
     */
    fun reload() {
        val state = current.value
        if (state.loading || state.saving) return
        current.value =
            preserveConflict(
                state,
                state.copy(loading = true, errorMessageRes = null),
            )
        viewModelScope.launch { loadTask() }
    }

    fun save() {
        val state = current.value
        if (state.loading || state.saving || state.remotes.isEmpty()) return
        val validationError =
            if (state.reloadRequired) {
                state.reloadMessageRes
            } else {
                validationErrorFor(state, taskId)
            }
        if (validationError != null) {
            if (!state.reloadRequired) {
                current.value =
                    preserveConflict(
                        state,
                        state.copy(validationMessageRes = validationError),
                    )
            }
            viewModelScope.launch { effectsChannel.send(Effect.ValidationError(validationError)) }
            return
        }
        current.value =
            preserveConflict(
                state,
                state.copy(
                    saving = true,
                    errorMessageRes = null,
                    validationMessageRes = null,
                ),
            )
        viewModelScope.launch {
            try {
                val task =
                    Task(if (state.existingTask) taskId else 0L).apply {
                        title = state.title
                        remoteId = state.remoteId
                        remoteType =
                            state.remotes.firstOrNull { it.name == state.remoteId }?.type ?: 0
                        remotePath = state.remotePath
                        remoteRootMode = state.remoteRootMode
                        localPath = state.localPath
                        direction = state.direction
                        md5sum = state.md5sum
                        wifionly = state.wifiOnly
                        deleteExcluded = state.deleteExcluded
                        filterId = state.filterId
                        onFailFollowup = state.onFailFollowup
                        onSuccessFollowup = state.onSuccessFollowup
                    }
                if (persistTask(state, task)) {
                    effectsChannel.send(Effect.Finished)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportOperationFailure(current, effectsChannel)
            }
        }
    }

    private suspend fun persistTask(
        state: UiState,
        task: Task,
    ): Boolean {
        var saved = true
        val expectedIdentity = loadedIdentity
        val latestFilters =
            if (state.existingTask && state.filterId != null) {
                repository.allFilters()
            } else {
                null
            }
        val filterRulesChanged = hasChangedFilterRules(state, latestFilters)
        val identityChanged =
            expectedIdentity != null &&
                (task.syncIdentity() != expectedIdentity || filterRulesChanged)
        val directionChanged = state.direction != loadedDirection
        if (!state.existingTask) {
            repository.createTask(task)
            current.value = current.value.copy(saving = false)
        } else if (expectedIdentity == null) {
            reportOperationFailure(current, effectsChannel)
            saved = false
        } else if (!identityChanged && !directionChanged) {
            if (repository.updateTaskPreservingDirection(task) == 0) {
                handleConditionalUpdateFailure(
                    task.id,
                    expectedIdentity,
                    loadedDirection ?: task.direction,
                )
                saved = false
            } else {
                val preservedDirection =
                    repository.getTask(task.id)?.direction ?: state.direction
                applySavedTask(state, task, preservedDirection, latestFilters)
            }
        } else {
            val targetDirection =
                reinitializedDirection(state.direction, loadedDirection, identityChanged)
            task.direction = targetDirection
            val expectedDirection = expectedIdentity.expectedDirectionOr(task.direction)
            if (!updateTaskWithBisyncReinitializationFallback(task, expectedIdentity, targetDirection)) {
                handleConditionalUpdateFailure(
                    task.id,
                    expectedIdentity,
                    expectedDirection,
                    targetDirection,
                )
                saved = false
            } else {
                applySavedTask(state, task, targetDirection, latestFilters)
            }
        }
        return saved
    }

    private suspend fun updateTaskWithBisyncReinitializationFallback(
        task: Task,
        expectedIdentity: TaskSyncIdentity,
        targetDirection: Int,
    ): Boolean {
        val alternateDirection =
            if (targetDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
                when (expectedIdentity.expectedDirectionOr(task.direction)) {
                    SyncDirectionObject.SYNC_BIDIRECTIONAL -> SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
                    SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> SyncDirectionObject.SYNC_BIDIRECTIONAL
                    else -> null
                }
            } else {
                null
            }
        return repository.updateTaskIfIdentityCurrent(task, expectedIdentity) > 0 ||
            (
                alternateDirection != null &&
                    repository.updateTaskIfIdentityCurrent(
                        task,
                        expectedIdentity.withExpectedDirection(alternateDirection),
                    ) > 0
            )
    }

    private fun hasChangedFilterRules(
        state: UiState,
        latestFilters: List<Filter>?,
    ): Boolean {
        if (!state.existingTask || state.filterId == null) {
            return false
        }
        val currentFilter = latestFilters?.firstOrNull { it.id == state.filterId }
        val loadedRules = loadedFilterRules[state.filterId]
        return currentFilter != null &&
            loadedRules != null &&
            currentFilter.ruleSignature() != loadedRules
    }

    private fun applySavedTask(
        state: UiState,
        task: Task,
        direction: Int,
        latestFilters: List<Filter>?,
    ) {
        loadedDirection = direction
        loadedIdentity = task.syncIdentity()
        rememberLoadedFilterRules(state, latestFilters)
        current.value =
            current.value.copy(
                saving = false,
                direction = direction,
                filters = latestFilters ?: current.value.filters,
                reloadRequired = false,
                errorMessageRes = null,
                validationMessageRes = null,
                revision = current.value.revision + 1,
            )
    }

    private fun rememberLoadedFilterRules(
        state: UiState,
        latestFilters: List<Filter>?,
    ) {
        val filterId = state.filterId ?: return
        val currentFilter = latestFilters?.firstOrNull { it.id == filterId } ?: return
        loadedFilterRules[filterId] = currentFilter.ruleSignature()
    }

    private suspend fun handleConditionalUpdateFailure(
        taskId: Long,
        expectedIdentity: TaskSyncIdentity,
        expectedDirection: Int,
        targetDirection: Int = expectedDirection,
    ) {
        val messageRes =
            try {
                val stored = repository.getTask(taskId)
                when {
                    stored == null -> {
                        R.string.taskactivity_task_not_found
                    }

                    stored.syncIdentity() != expectedIdentity ||
                        !directionCompatibleWithFailure(
                            stored.direction,
                            expectedDirection,
                            targetDirection,
                        ) -> {
                        R.string.agent3_task_edit_conflict_reload
                    }

                    // The update already failed and the row could not be verified. A re-read can
                    // also observe the expected identity again after another writer changed it
                    // away and back, so any zero-row outcome must require an explicit reload
                    // instead of allowing an unverified retry to overwrite concurrent changes.
                    else -> {
                        R.string.operation_failed
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                R.string.operation_failed
            }
        current.value =
            current.value.copy(
                loading = false,
                saving = false,
                errorMessageRes = messageRes,
                reloadRequired = true,
            )
        effectsChannel.send(Effect.ValidationError(messageRes))
    }

    companion object {
        internal fun factory(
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

private fun Filter.ruleSignature(): List<Pair<Int, String>> =
    getFilters().map { entry -> entry.filterType to entry.filter }

private fun validationErrorFor(
    state: TaskEditorViewModel.UiState,
    taskId: Long,
): Int? =
    when {
        state.localPath.isEmpty() -> {
            R.string.task_data_validation_error_no_local_path
        }

        state.remotePath.isEmpty() -> {
            R.string.task_data_validation_error_no_remote_path
        }

        state.remoteRootMode == null &&
            state.remotes
                .firstOrNull { it.name == state.remoteId }
                ?.isRemoteType(RemoteItem.SFTP) == true &&
            SyncRemoteTarget.legacySftpPathRequiresReselection(state.remotePath) -> {
            R.string.task_data_validation_error_reselect_remote_path
        }

        followupCycleExists(state, taskId) -> {
            R.string.agent3_task_edit_followup_cycle
        }

        else -> {
            null
        }
    }

private fun followupCycleExists(
    state: TaskEditorViewModel.UiState,
    taskId: Long,
): Boolean {
    val candidateId = if (state.existingTask) taskId else Long.MIN_VALUE
    val candidate =
        Task(candidateId).apply {
            onFailFollowup = state.onFailFollowup
            onSuccessFollowup = state.onSuccessFollowup
        }
    val graph = state.tasks.filter { it.id != candidateId } + candidate
    return hasFollowupCycle(graph)
}

@Suppress("LongParameterList")
private fun loadedEditorState(
    existing: Task?,
    remotes: List<RemoteItem>,
    tasks: List<Task>,
    filters: List<Filter>,
): TaskEditorViewModel.UiState {
    val remoteNames = remotes.map { it.name }
    val taskIds = tasks.map { it.id }.toSet()
    val selectedRemote =
        existing?.remoteId?.takeIf { it in remoteNames }
            ?: remotes.firstOrNull()?.name.orEmpty()
    val direction = existing?.direction?.takeIf { it in 1..6 } ?: 1
    val savedRemoteTask = existing?.takeIf { selectedRemote == it.remoteId }
    val filterId =
        existing?.filterId?.takeIf { id ->
            filters.any { it.id == id }
        }
    return TaskEditorViewModel.UiState(
        loading = false,
        existingTask = existing != null,
        currentTaskId = existing?.id ?: 0L,
        remotes = remotes,
        tasks = tasks,
        filters = filters,
        title = existing?.title.orEmpty(),
        remoteId = selectedRemote,
        remotePath = savedRemoteTask?.remotePath.orEmpty(),
        remoteRootMode = savedRemoteTask?.remoteRootMode,
        localPath = existing?.localPath.orEmpty(),
        direction = direction,
        md5sum = existing?.md5sum ?: false,
        wifiOnly = existing?.wifionly ?: false,
        deleteExcluded = existing?.deleteExcluded ?: false,
        filterId = filterId,
        onFailFollowup =
            existing?.onFailFollowup?.takeIf { it == -1L || it in taskIds }
                ?: -1L,
        onSuccessFollowup =
            existing?.onSuccessFollowup?.takeIf { it == -1L || it in taskIds }
                ?: -1L,
    )
}

private fun reinitializedDirection(
    currentDirection: Int,
    loadedDirection: Int?,
    identityChanged: Boolean,
): Int {
    // Changing any synchronization input invalidates incremental bisync state,
    // so an already-incremental bidirectional task must reset to --resync.
    val requiresReinitialization =
        identityChanged &&
            loadedDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL &&
            currentDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL
    return if (requiresReinitialization) {
        SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
    } else {
        currentDirection
    }
}

private fun preserveConflict(
    previous: TaskEditorViewModel.UiState,
    next: TaskEditorViewModel.UiState,
): TaskEditorViewModel.UiState =
    if (previous.reloadRequired) {
        next.copy(
            reloadRequired = true,
            errorMessageRes = previous.reloadMessageRes,
            validationMessageRes = null,
        )
    } else {
        next
    }

private fun directionCompatibleWithFailure(
    storedDirection: Int,
    expectedDirection: Int,
    targetDirection: Int,
): Boolean {
    if (storedDirection == expectedDirection) return true
    val bisyncReinitialization =
        targetDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL &&
            (
                storedDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL ||
                    storedDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
            )
    return bisyncReinitialization
}

private suspend fun reportOperationFailure(
    current: MutableStateFlow<TaskEditorViewModel.UiState>,
    effects: Channel<TaskEditorViewModel.Effect>,
) {
    val state = current.value
    val messageRes =
        if (state.reloadRequired) {
            state.reloadMessageRes
        } else {
            R.string.operation_failed
        }
    current.value =
        preserveConflict(
            state,
            state.copy(
                loading = false,
                saving = false,
                errorMessageRes = messageRes,
                validationMessageRes = null,
            ),
        )
    effects.send(TaskEditorViewModel.Effect.ValidationError(messageRes))
}
