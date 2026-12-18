package ca.pkay.rcloneexplorer.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setAppUpdates
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class OnboardingUiState(
    val slides: List<OnboardingSlide> = emptyList(),
    val currentIndex: Int = 0,
    val appUpdatesEnabled: Boolean = false,
    val optimizationRequested: Boolean = false,
    val notificationsRequested: Boolean = false,
    val finishRequested: Boolean = false,
) {
    val currentSlide: OnboardingSlide?
        get() = slides.getOrNull(currentIndex)

    val isLastSlide: Boolean
        get() = slides.isNotEmpty() && currentIndex == slides.lastIndex
}

internal sealed interface OnboardingAction {
    data object Advance : OnboardingAction

    data object RequestStorage : OnboardingAction

    data object RequestNotifications : OnboardingAction

    data object RequestBatteryOptimization : OnboardingAction

    data object Finish : OnboardingAction

    data object None : OnboardingAction
}

/**
 * Serializes the onboarding opt-in update writes and keeps slide, permission-request and
 * completion state alive across configuration changes.
 */
internal class OnboardingViewModel(
    private val settingsStore: SettingsStore,
) : ViewModel() {
    private val mutableState = MutableStateFlow(OnboardingUiState())
    val state = mutableState.asStateFlow()

    private var pendingWrite: Job? = null
    private var initialized = false

    fun initialize(
        input: OnboardingStartupInput,
        savedState: OnboardingSavedState? = null,
    ) {
        if (initialized) return
        initialized = true
        val plan = buildOnboardingPlan(input)
        val restoredSlides =
            savedState
                ?.slideIds
                ?.takeIf { it.isNotEmpty() }
                ?.map(::slideFor)
        val resetAppUpdates =
            plan.resetAppUpdates && (savedState == null || !savedState.appUpdatesEnabled)
        if (resetAppUpdates) {
            setAppUpdates(false)
        }
        val slides = restoredSlides ?: plan.slides
        val restoredIndex = restoredIndex(savedState, slides)
        mutableState.value =
            OnboardingUiState(
                slides = slides,
                currentIndex = restoredIndex,
                appUpdatesEnabled =
                    if (resetAppUpdates) {
                        false
                    } else {
                        savedState?.appUpdatesEnabled ?: false
                    },
                optimizationRequested = savedState?.optimizationRequested ?: false,
                notificationsRequested = savedState?.notificationsRequested ?: false,
                finishRequested = savedState?.finishRequested ?: false,
            )
        if (!resetAppUpdates && savedState?.appUpdatesEnabled == true) {
            setAppUpdates(true)
        }
    }

    private fun restoredIndex(
        savedState: OnboardingSavedState?,
        slides: List<OnboardingSlide>,
    ): Int {
        val restoredById =
            savedState?.currentSlideId?.let { id ->
                slides.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            }
        return restoredById
            ?: savedState?.currentIndex?.coerceIn(
                0,
                (slides.size - 1).coerceAtLeast(0),
            )
            ?: 0
    }

    @Suppress("TooGenericExceptionCaught")
    fun setAppUpdates(value: Boolean) {
        val current = mutableState.value
        if (current.slides.isNotEmpty() && current.currentSlide != null) {
            mutableState.value = current.copy(appUpdatesEnabled = value)
        }
        val previous = pendingWrite
        pendingWrite =
            viewModelScope.launch {
                try {
                    previous?.join()
                    settingsStore.setAppUpdates(value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    FLog.e("OnboardingViewModel", "Unable to persist update opt-in", e)
                }
            }
    }

    fun onPrimaryAction(storageGranted: Boolean): OnboardingAction {
        val current = mutableState.value
        val slide = current.currentSlide
        if (current.finishRequested || slide == null) return OnboardingAction.None
        val canLeave =
            when (slide.id) {
                OnboardingSlideId.STORAGE -> storageGranted
                OnboardingSlideId.NOTIFICATIONS -> current.notificationsRequested
                OnboardingSlideId.BATTERY_OPTIMIZATION -> current.optimizationRequested
                else -> true
            }
        return if (canLeave) {
            advance(current)
        } else {
            requestRequiredPermission(current, slide)
        }
    }

    private fun requestRequiredPermission(
        current: OnboardingUiState,
        slide: OnboardingSlide,
    ): OnboardingAction =
        when (slide.id) {
            OnboardingSlideId.STORAGE -> {
                OnboardingAction.RequestStorage
            }

            OnboardingSlideId.NOTIFICATIONS -> {
                mutableState.value = current.copy(notificationsRequested = true)
                OnboardingAction.RequestNotifications
            }

            OnboardingSlideId.BATTERY_OPTIMIZATION -> {
                mutableState.value = current.copy(optimizationRequested = true)
                OnboardingAction.RequestBatteryOptimization
            }

            else -> {
                OnboardingAction.None
            }
        }

    private fun advance(current: OnboardingUiState): OnboardingAction =
        if (current.isLastSlide) {
            mutableState.value = current.copy(finishRequested = true)
            OnboardingAction.Finish
        } else {
            mutableState.value = current.copy(currentIndex = current.currentIndex + 1)
            OnboardingAction.Advance
        }

    fun goBack(): Boolean {
        val current = mutableState.value
        if (current.finishRequested || current.currentIndex <= 0) return false
        mutableState.value = current.copy(currentIndex = current.currentIndex - 1)
        return true
    }

    fun savedState(): OnboardingSavedState {
        val current = mutableState.value
        return OnboardingSavedState(
            currentSlideId = current.currentSlide?.id,
            currentIndex = current.currentIndex,
            appUpdatesEnabled = current.appUpdatesEnabled,
            optimizationRequested = current.optimizationRequested,
            notificationsRequested = current.notificationsRequested,
            finishRequested = current.finishRequested,
            slideIds = current.slides.map { it.id },
        )
    }

    suspend fun awaitPendingWrite() {
        while (true) {
            val job = pendingWrite ?: return
            job.join()
            if (pendingWrite === job) return
        }
    }

    companion object {
        fun factory(settingsStore: SettingsStore): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(OnboardingViewModel::class.java))
                    return OnboardingViewModel(settingsStore) as T
                }
            }
    }
}
