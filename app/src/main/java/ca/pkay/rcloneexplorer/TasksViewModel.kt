package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.appContainer
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class TasksViewModel(application: Application) : AndroidViewModel(application) {
    data class UiState(
        val loading: Boolean = true,
        val tasks: List<Task> = emptyList(),
        val revision: Long = 0
    )

    private val repository = application.appContainer.dataRepository
    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()
    private var refreshJob: Job? = null
    private var revision = 0L

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val tasks = repository.allTasks()
            current.value = UiState(loading = false, tasks = tasks, revision = ++revision)
        }
    }

    suspend fun copyTask(task: Task): Task = repository.createTask(task, false)

    suspend fun deleteTask(task: Task) {
        repository.deleteTask(task.id)
    }
}
