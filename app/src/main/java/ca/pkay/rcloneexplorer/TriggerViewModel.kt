package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.appContainer
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class TriggerViewModel(application: Application) : AndroidViewModel(application) {
    data class UiState(
        val loading: Boolean = true,
        val hasTasks: Boolean = false,
        val triggers: List<Trigger> = emptyList(),
        val taskTitles: Map<Long, String> = emptyMap(),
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
            val triggers = repository.allTriggers()
            current.value = UiState(
                loading = false,
                hasTasks = tasks.isNotEmpty(),
                triggers = triggers,
                taskTitles = tasks.associate { it.id to it.title },
                revision = ++revision
            )
        }
    }

    suspend fun updateTrigger(trigger: Trigger) {
        repository.updateTrigger(trigger)
    }

    suspend fun copyTrigger(trigger: Trigger): Trigger = repository.createTrigger(trigger, false)

    suspend fun deleteTrigger(trigger: Trigger) {
        repository.deleteTrigger(trigger.id)
    }
}
