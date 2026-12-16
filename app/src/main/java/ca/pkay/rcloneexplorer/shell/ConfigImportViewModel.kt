package ca.pkay.rcloneexplorer.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface ConfigImportState {
    data object Idle : ConfigImportState

    data object Running : ConfigImportState

    data class Completed(
        val decision: ImportResultDecision,
    ) : ConfigImportState
}

/**
 * Retains the configuration import transaction across configuration changes and exposes its
 * result until the current Activity instance acknowledges handling it.
 */
internal class ConfigImportViewModel(
    private val importDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ConfigImportState>(ConfigImportState.Idle)
    val state: StateFlow<ConfigImportState> = mutableState.asStateFlow()

    @Suppress("TooGenericExceptionCaught")
    fun startImport(
        safPreferenceEnabled: () -> Boolean,
        importConfig: suspend () -> ConfigBackupManager.ImportResult,
        clearPreferences: suspend () -> Boolean,
        enableSaf: suspend () -> Boolean = { true },
    ): Boolean {
        if (!mutableState.compareAndSet(ConfigImportState.Idle, ConfigImportState.Running)) return false
        viewModelScope.launch {
            var published = false
            try {
                // Keep the commit, cleanup and publication on one dispatcher. A cancelled
                // handoff back to Main must not discard a successful import.
                withContext(importDispatcher) {
                    ConfigTransferCoordinator.runImportTransaction(
                        safPreferenceEnabled = safPreferenceEnabled,
                        importConfig = importConfig,
                        clearPreferences = clearPreferences,
                        enableSaf = enableSaf,
                        publishResult = {
                            published = true
                            mutableState.value = ConfigImportState.Completed(it)
                        },
                    )
                }
            } catch (e: CancellationException) {
                if (!published) mutableState.compareAndSet(ConfigImportState.Running, ConfigImportState.Idle)
                throw e
            } catch (_: Exception) {
                if (published) return@launch
                mutableState.value =
                    ConfigImportState.Completed(
                        ImportResultDecision.Failure(R.string.copying_rclone_config_fail),
                    )
            }
        }
        return true
    }

    fun acknowledgeResult() {
        if (mutableState.value is ConfigImportState.Completed) {
            mutableState.value = ConfigImportState.Idle
        }
    }

    companion object {
        fun factory(): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(ConfigImportViewModel::class.java))
                    return ConfigImportViewModel() as T
                }
            }
    }
}
