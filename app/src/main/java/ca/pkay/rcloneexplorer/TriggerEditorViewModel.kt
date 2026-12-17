package ca.pkay.rcloneexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class TriggerEditorViewModel(
    private val repository: DataRepository,
    private val triggerId: Long,
    private val queueTrigger: suspend (Trigger) -> Unit,
) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val saving: Boolean = false,
        val existingTrigger: Boolean = false,
        val tasks: List<Task> = emptyList(),
        val title: String = "",
        val enabled: Boolean = true,
        val type: Int = Trigger.TRIGGER_TYPE_SCHEDULE,
        val time: Int = 0,
        val weekdaysMask: Int = DEFAULT_WEEKDAYS,
        val targetTaskId: Long = 0L,
        val validationMessageRes: Int? = null,
        val errorMessageRes: Int? = null,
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

    private var loadedId: Long = Trigger.TRIGGER_ID_DOESNTEXIST
    private var loadedTargetTaskId: Long = 0L

    init {
        viewModelScope.launch {
            try {
                val tasks = repository.allTasks()
                val trigger =
                    if (triggerId != 0L) {
                        val loaded = repository.getTrigger(triggerId)
                        if (loaded == null) {
                            current.value = UiState(loading = false)
                            effectsChannel.send(Effect.NotFound)
                            return@launch
                        }
                        loaded
                    } else {
                        Trigger(Trigger.TRIGGER_ID_DOESNTEXIST)
                    }
                loadedId = trigger.id
                loadedTargetTaskId = trigger.triggerTarget
                val existing = trigger.id != Trigger.TRIGGER_ID_DOESNTEXIST
                val target =
                    when {
                        tasks.any { it.id == trigger.triggerTarget } -> trigger.triggerTarget
                        existing -> 0L
                        else -> tasks.firstOrNull()?.id ?: 0L
                    }
                val type =
                    if (trigger.type == Trigger.TRIGGER_TYPE_INTERVAL) {
                        Trigger.TRIGGER_TYPE_INTERVAL
                    } else {
                        Trigger.TRIGGER_TYPE_SCHEDULE
                    }
                val time =
                    if (type == Trigger.TRIGGER_TYPE_INTERVAL &&
                        trigger.time !in INTERVAL_OPTIONS
                    ) {
                        DEFAULT_INTERVAL_MINUTES
                    } else {
                        trigger.time
                    }
                current.value =
                    UiState(
                        loading = false,
                        existingTrigger = trigger.id != Trigger.TRIGGER_ID_DOESNTEXIST,
                        tasks = tasks,
                        title = trigger.title,
                        enabled = trigger.isEnabled,
                        type = type,
                        time = time,
                        weekdaysMask = trigger.getWeekdays(),
                        targetTaskId = target,
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportOperationFailure()
            }
        }
    }

    fun setTitle(value: String) {
        current.value =
            current.value.copy(
                title = value,
                validationMessageRes = null,
            )
    }

    fun setEnabled(value: Boolean) {
        current.value =
            current.value.copy(
                enabled = value,
                validationMessageRes = null,
            )
    }

    fun setType(value: Int) {
        val state = current.value
        val type =
            if (value == Trigger.TRIGGER_TYPE_INTERVAL) {
                Trigger.TRIGGER_TYPE_INTERVAL
            } else {
                Trigger.TRIGGER_TYPE_SCHEDULE
            }
        val time =
            if (type == Trigger.TRIGGER_TYPE_INTERVAL && state.time !in INTERVAL_OPTIONS) {
                DEFAULT_INTERVAL_MINUTES
            } else {
                state.time
            }
        current.value =
            state.copy(
                type = type,
                time = time,
                validationMessageRes = null,
            )
    }

    fun setIntervalMinutes(minutes: Int) {
        if (minutes !in INTERVAL_OPTIONS) return
        current.value =
            current.value.copy(
                time = minutes,
                validationMessageRes = null,
            )
    }

    fun setTimeOfDay(
        hourOfDay: Int,
        minute: Int,
    ) {
        if (hourOfDay !in 0..23 || minute !in 0..59) return
        current.value =
            current.value.copy(
                time = hourOfDay * 60 + minute,
                validationMessageRes = null,
            )
    }

    fun setWeekday(
        day: Int,
        enabled: Boolean,
    ) {
        if (day !in 0..6) return
        val state = current.value
        val mask =
            if (enabled) {
                state.weekdaysMask or (1 shl day)
            } else {
                state.weekdaysMask and (1 shl day).inv()
            }
        current.value =
            state.copy(
                weekdaysMask = mask,
                validationMessageRes = null,
            )
    }

    fun setTargetTask(taskId: Long) {
        val state = current.value
        if (state.tasks.none { it.id == taskId }) return
        current.value =
            state.copy(
                targetTaskId = taskId,
                validationMessageRes = null,
            )
    }

    fun save() {
        val state = current.value
        if (state.loading || state.saving) return
        val validationError = validationErrorFor(state)
        if (validationError != null) {
            current.value =
                state.copy(
                    validationMessageRes = validationError,
                    errorMessageRes = null,
                )
            sendError(validationError)
            return
        }
        current.value =
            state.copy(
                saving = true,
                validationMessageRes = null,
                errorMessageRes = null,
            )
        viewModelScope.launch {
            try {
                val targetId =
                    state.targetTaskId.takeIf { id -> state.tasks.any { it.id == id } }
                        ?: loadedTargetTaskId
                val trigger =
                    Trigger(if (state.existingTrigger) loadedId else Trigger.TRIGGER_ID_DOESNTEXIST)
                        .apply {
                            title = state.title
                            isEnabled = state.enabled
                            type = state.type
                            time = state.time
                            triggerTarget = targetId
                            setWeekdays(state.weekdaysMask.toByte())
                        }
                val stored =
                    if (state.existingTrigger) {
                        repository.updateTrigger(trigger)
                        trigger
                    } else {
                        repository.createTrigger(trigger)
                    }
                loadedId = stored.id
                loadedTargetTaskId = stored.triggerTarget
                current.value = current.value.copy(saving = false, existingTrigger = true)
                queueTrigger(stored)
                current.value = current.value.copy(saving = false)
                effectsChannel.send(Effect.Finished)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportOperationFailure()
            }
        }
    }

    private suspend fun reportOperationFailure() {
        current.value =
            current.value.copy(
                loading = false,
                saving = false,
                validationMessageRes = null,
                errorMessageRes = R.string.operation_failed,
            )
        effectsChannel.send(Effect.ValidationError(R.string.operation_failed))
    }

    private fun validationErrorFor(state: UiState): Int? =
        when {
            state.title.isBlank() -> R.string.trigger_save_notitle

            state.tasks.isEmpty() -> R.string.trigger_save_notasks

            state.tasks.none { it.id == state.targetTaskId } &&
                (state.enabled || !state.existingTrigger) -> R.string.trigger_save_notasks

            else -> null
        }

    private fun sendError(messageRes: Int) {
        viewModelScope.launch {
            effectsChannel.send(Effect.ValidationError(messageRes))
        }
    }

    companion object {
        internal const val DEFAULT_WEEKDAYS = 0b01111111

        internal val INTERVAL_OPTIONS = listOf(15, 30, 60, 120)

        internal const val DEFAULT_INTERVAL_MINUTES = 60

        fun factory(
            repository: DataRepository,
            triggerId: Long,
            queueTrigger: suspend (Trigger) -> Unit,
        ) = object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return TriggerEditorViewModel(
                    repository = repository,
                    triggerId = triggerId,
                    queueTrigger = queueTrigger,
                ) as T
            }
        }
    }
}
