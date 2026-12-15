package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed interface ImportStartDecision<out T> {
    data object WarnOverwrite : ImportStartDecision<Nothing>

    data class AskUseExternalConfig<T>(
        val uri: T,
    ) : ImportStartDecision<T>

    data object PickImportFile : ImportStartDecision<Nothing>
}

sealed interface ExportStartDecision {
    data class CreateDocument(
        val fileName: String,
    ) : ExportStartDecision

    data object NoConfigFound : ExportStartDecision
}

sealed interface ImportResultDecision {
    data class Failure(
        val messageRes: Int,
    ) : ImportResultDecision

    data class Succeeded(
        val tryEnableSaf: Boolean,
        val clearPreferences: Boolean,
    ) : ImportResultDecision
}

data class ImportPostImportPlan(
    val removeAllShortcuts: Boolean,
    val requireConfigPassword: Boolean,
    val cancelRemoteRefresh: Boolean,
    val renderEmptyPinnedRemotes: Boolean,
    val refreshPinnedRemotesWithShortcuts: Boolean,
    val showRemotes: Boolean,
)

/** Pure config import/export branches; the activity adapter owns lifecycle and pickers. */
internal object ConfigTransferCoordinator {
    private const val BACKUP_TIMESTAMP_PATTERN = "yyyy-MM-dd_HHmmss"

    fun canRunConfigOperation(
        isFinishing: Boolean,
        isDestroyed: Boolean,
        isStateSaved: Boolean,
    ): Boolean = !isFinishing && !isDestroyed && !isStateSaved

    fun <T> startImport(
        configExists: Boolean,
        externalConfig: () -> T?,
    ): ImportStartDecision<T> =
        if (configExists) {
            ImportStartDecision.WarnOverwrite
        } else {
            decisionForExternalConfig(externalConfig())
        }

    fun <T> afterOverwriteConfirmed(externalConfig: T?): ImportStartDecision<T> =
        decisionForExternalConfig(externalConfig)

    private fun <T> decisionForExternalConfig(externalConfig: T?): ImportStartDecision<T> =
        if (externalConfig != null) {
            ImportStartDecision.AskUseExternalConfig(externalConfig)
        } else {
            ImportStartDecision.PickImportFile
        }

    fun startExport(
        configExists: Boolean,
        appName: String,
        timestampMillis: Long,
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ExportStartDecision {
        if (!configExists) return ExportStartDecision.NoConfigFound
        val formatter =
            SimpleDateFormat(BACKUP_TIMESTAMP_PATTERN, locale).apply {
                this.timeZone = timeZone
            }
        val timestamp = formatter.format(Date(timestampMillis))
        return ExportStartDecision.CreateDocument("$appName-backup-$timestamp.zip")
    }

    fun afterImport(
        result: ConfigBackupManager.ImportResult,
        safPreferenceEnabled: Boolean,
    ): ImportResultDecision =
        when (result) {
            is ConfigBackupManager.ImportResult.Failure -> {
                ImportResultDecision.Failure(importErrorMessageRes(result))
            }

            ConfigBackupManager.ImportResult.Success -> {
                ImportResultDecision.Succeeded(
                    tryEnableSaf = safPreferenceEnabled,
                    clearPreferences = true,
                )
            }
        }

    fun afterImportConfigEncryptionChecked(configEncrypted: Boolean): ImportPostImportPlan =
        if (configEncrypted) {
            ImportPostImportPlan(
                removeAllShortcuts = false,
                requireConfigPassword = true,
                cancelRemoteRefresh = true,
                renderEmptyPinnedRemotes = true,
                refreshPinnedRemotesWithShortcuts = false,
                showRemotes = false,
            )
        } else {
            ImportPostImportPlan(
                removeAllShortcuts = true,
                requireConfigPassword = false,
                cancelRemoteRefresh = false,
                renderEmptyPinnedRemotes = false,
                refreshPinnedRemotesWithShortcuts = true,
                showRemotes = true,
            )
        }

    fun importErrorMessageRes(result: ConfigBackupManager.ImportResult.Failure): Int {
        if (result.rollbackFailed) {
            return R.string.import_configuration_fail_rollback
        }
        return when (result.reason) {
            ConfigBackupManager.ImportFailure.RCLONE_CONF_NOT_VALID,
            ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF,
            -> {
                R.string.import_configuration_fail_rclone
            }

            ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF -> {
                R.string.import_configuration_fail_zip_conf_missing
            }

            ConfigBackupManager.ImportFailure.ZIP_NO_JSON,
            ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
            -> {
                R.string.import_configuration_fail_zip_json_missing
            }

            ConfigBackupManager.ImportFailure.UNSPECIFIED -> {
                R.string.copying_rclone_config_fail
            }
        }
    }
}
