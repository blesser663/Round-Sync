@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.preferences.setAppNotificationReports
import ca.pkay.rcloneexplorer.preferences.setAppUpdates
import de.felixnuesse.extract.updates.UpdateChecker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class NotificationPreferencesViewModel(
    settings: Flow<SettingsSnapshot>,
    private val writeAppUpdates: suspend (Boolean) -> Unit,
    private val writeNotificationReports: suspend (Boolean) -> Unit,
    private val isManagedInstallation: () -> Boolean,
    private val scheduleUpdates: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    data class UiState(
        val snapshot: SettingsSnapshot? = null,
        val showUpdateGroup: Boolean? = null,
    )

    private val current = MutableStateFlow(UiState())
    val state = current.asStateFlow()
    private val appUpdatesLock = Mutex()

    init {
        viewModelScope.launch {
            settings.collect { snapshot -> current.update { it.copy(snapshot = snapshot) } }
        }
        viewModelScope.launch {
            val managed = withContext(ioDispatcher) { isManagedInstallation() }
            current.update { it.copy(showUpdateGroup = !managed) }
        }
    }

    fun setAppUpdates(enabled: Boolean) {
        viewModelScope.launch {
            appUpdatesLock.withLock {
                writeAppUpdates(enabled)
                withContext(ioDispatcher) { scheduleUpdates() }
            }
        }
    }

    fun setNotificationReports(enabled: Boolean) {
        viewModelScope.launch {
            writeNotificationReports(enabled)
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val store = appContext.appContainer.settingsStore
                    return NotificationPreferencesViewModel(
                        settings = store.settings,
                        writeAppUpdates = { store.setAppUpdates(it) },
                        writeNotificationReports = { store.setAppNotificationReports(it) },
                        isManagedInstallation = { UpdateChecker(appContext).isManagedInstallation() },
                        scheduleUpdates = { UpdateChecker(appContext).schedule() },
                    ) as T
                }
            }
        }
    }
}
