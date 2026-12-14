package ca.pkay.rcloneexplorer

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
        val revision: Long = 0
    )

    private val repository = LocalDataRepository(application)
    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()
    private var refreshJob: Job? = null
    private var revision = 0L

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val (hasTasks, triggers) = repository.taskAndTriggerSnapshot()
            current.value = UiState(
                loading = false,
                hasTasks = hasTasks,
                triggers = triggers,
                revision = ++revision
            )
        }
    }
}
