package ca.pkay.rcloneexplorer.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface ConfigImportState {
    data object Idle : ConfigImportState

    data object Running : ConfigImportState

    data class Completed(
        val decision: ImportResultDecision,
    ) : ConfigImportState
}

internal fun interface ImportTransactionRunner {
    suspend fun run(
        safPreferenceEnabled: () -> Boolean,
        importConfig: suspend () -> ConfigBackupManager.ImportResult,
        clearPreferences: suspend () -> Boolean,
    ): ImportResultDecision
}

/**
 * Retains the configuration import transaction across configuration changes and exposes its
 * result until the current Activity instance acknowledges handling it.
 */
internal class ConfigImportViewModel(
    private val runner: ImportTransactionRunner =
        ImportTransactionRunner { safPreferenceEnabled, importConfig, clearPreferences ->
            ConfigTransferCoordinator.runImportTransaction(
                safPreferenceEnabled = safPreferenceEnabled,
                importConfig = importConfig,
                clearPreferences = clearPreferences,
            )
        },
) : ViewModel() {
    private val mutableState = MutableStateFlow<ConfigImportState>(ConfigImportState.Idle)
    val state: StateFlow<ConfigImportState> = mutableState.asStateFlow()
    private var importJob: Job? = null

    @Suppress("TooGenericExceptionCaught")
    fun startImport(
        safPreferenceEnabled: () -> Boolean,
        importConfig: suspend () -> ConfigBackupManager.ImportResult,
        clearPreferences: suspend () -> Boolean,
    ): Boolean {
        if (importJob?.isActive == true || mutableState.value is ConfigImportState.Completed) {
            return false
        }
        mutableState.value = ConfigImportState.Running
        importJob =
            viewModelScope.launch {
                try {
                    val decision = runner.run(safPreferenceEnabled, importConfig, clearPreferences)
                    mutableState.value = ConfigImportState.Completed(decision)
                } catch (e: CancellationException) {
                    mutableState.compareAndSet(ConfigImportState.Running, ConfigImportState.Idle)
                    throw e
                } catch (_: Exception) {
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
