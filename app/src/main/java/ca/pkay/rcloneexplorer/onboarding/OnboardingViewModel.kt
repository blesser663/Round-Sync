package ca.pkay.rcloneexplorer.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setAppUpdates
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Serializes the onboarding opt-in update writes and keeps them alive across configuration changes.
 */
internal class OnboardingViewModel(
    private val settingsStore: SettingsStore,
) : ViewModel() {
    private var pendingWrite: Job? = null

    fun setAppUpdates(value: Boolean) {
        val previous = pendingWrite
        pendingWrite =
            viewModelScope.launch {
                previous?.join()
                settingsStore.setAppUpdates(value)
            }
    }

    suspend fun awaitPendingWrite() {
        pendingWrite?.join()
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
