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
import java.io.IOException

internal data class OnboardingUiState(
    val slides: List<OnboardingSlide> = emptyList(),
    val currentIndex: Int = 0,
    val appUpdatesEnabled: Boolean = false,
    val appUpdatesSaveFailed: Boolean = false,
    val appUpdatesRetryValue: Boolean? = null,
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
    private var writeSequence = 0L
    private var latestWrite = 0L
    private var confirmedAppUpdates = false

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
        val slides = restoredSlides ?: plan.slides
        val restoredIndex = restoredIndex(savedState, slides)
        confirmedAppUpdates = input.updatesAlreadyEnabled
        val retry = savedState?.appUpdatesRetryValue?.takeIf { it != confirmedAppUpdates }
        val enabled =
            if (savedState?.appUpdatesRetryValue != null) {
                confirmedAppUpdates
            } else {
                savedState?.appUpdatesEnabled ?: false
            }
        mutableState.value =
            OnboardingUiState(
                slides = slides,
                currentIndex = restoredIndex,
                appUpdatesEnabled = enabled,
                appUpdatesSaveFailed = retry != null,
                appUpdatesRetryValue = retry,
                optimizationRequested = savedState?.optimizationRequested ?: false,
                notificationsRequested = savedState?.notificationsRequested ?: false,
                finishRequested = savedState?.finishRequested ?: false,
            )
        restoredUpdateWrite(savedState, plan.resetAppUpdates, confirmedAppUpdates)?.let(::setAppUpdates)
    }

    fun setAppUpdates(value: Boolean) {
        mutableState.value =
            mutableState.value.copy(
                appUpdatesEnabled = value,
                appUpdatesSaveFailed = false,
                appUpdatesRetryValue = null,
            )
        val requestId = ++writeSequence
        latestWrite = requestId
        val previous = pendingWrite
        pendingWrite =
            viewModelScope.launch {
                var failed = false
                try {
                    previous?.join()
                    settingsStore.setAppUpdates(value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    failed = true
                    FLog.e("OnboardingViewModel", "Unable to persist update opt-in", e)
                }
                onAppUpdatesWriteCompleted(requestId, value, failed)
            }
    }

    private fun onAppUpdatesWriteCompleted(
        requestId: Long,
        value: Boolean,
        failed: Boolean,
    ) {
        if (!failed) {
            confirmedAppUpdates = value
        }
        if (requestId != latestWrite) return
        if (!failed || confirmedAppUpdates == value) {
            mutableState.value =
                mutableState.value.copy(
                    appUpdatesEnabled = if (failed) confirmedAppUpdates else value,
                    appUpdatesSaveFailed = false,
                    appUpdatesRetryValue = null,
                )
        } else {
            mutableState.value =
                mutableState.value.copy(
                    appUpdatesEnabled = confirmedAppUpdates,
                    appUpdatesSaveFailed = true,
                    appUpdatesRetryValue = value,
                )
        }
    }

    fun retryAppUpdates() {
        val value = mutableState.value.appUpdatesRetryValue ?: return
        setAppUpdates(value)
    }

    fun keepSavedAppUpdates() {
        val current = mutableState.value
        if (!current.appUpdatesSaveFailed) return
        mutableState.value =
            current.copy(
                appUpdatesEnabled = confirmedAppUpdates,
                appUpdatesSaveFailed = false,
                appUpdatesRetryValue = null,
            )
    }

    fun onPrimaryAction(storageGranted: Boolean): OnboardingAction {
        val current = mutableState.value
        val slide = current.currentSlide
        return when {
            current.finishRequested || slide == null -> {
                OnboardingAction.None
            }

            !slide.canLeave(current, storageGranted) -> {
                requestRequiredPermission(current, slide)
            }

            current.isLastSlide && current.appUpdatesSaveFailed -> {
                OnboardingAction.None
            }

            current.isLastSlide -> {
                mutableState.value = current.copy(finishRequested = true)
                OnboardingAction.Finish
            }

            else -> {
                mutableState.value = current.copy(currentIndex = current.currentIndex + 1)
                OnboardingAction.Advance
            }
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
            appUpdatesWritePending = pendingWrite?.isActive == true,
            appUpdatesRetryValue = current.appUpdatesRetryValue,
        )
    }

    suspend fun awaitPendingWrite(): Boolean {
        var job = pendingWrite
        while (job != null) {
            job.join()
            job = pendingWrite?.takeIf { it !== job }
        }
        val current = mutableState.value
        if (!current.appUpdatesSaveFailed) return true
        if (current.finishRequested) {
            mutableState.value = current.copy(finishRequested = false)
        }
        return false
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

/**
 * A failed write awaits explicit retry. An interrupted opt-out must resume even though
 * its value looks identical to an untouched default.
 */
private fun restoredUpdateWrite(
    saved: OnboardingSavedState?,
    resetOnUpgrade: Boolean,
    confirmed: Boolean,
): Boolean? =
    when {
        saved?.appUpdatesRetryValue != null -> null
        saved?.appUpdatesWritePending == true -> saved.appUpdatesEnabled
        saved?.appUpdatesEnabled == true -> true.takeUnless { confirmed }
        resetOnUpgrade && (saved == null || confirmed) -> false
        else -> null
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

private fun OnboardingSlide.canLeave(
    state: OnboardingUiState,
    storageGranted: Boolean,
): Boolean =
    when (id) {
        OnboardingSlideId.STORAGE -> storageGranted
        OnboardingSlideId.NOTIFICATIONS -> state.notificationsRequested
        OnboardingSlideId.BATTERY_OPTIMIZATION -> state.optimizationRequested
        else -> true
    }
