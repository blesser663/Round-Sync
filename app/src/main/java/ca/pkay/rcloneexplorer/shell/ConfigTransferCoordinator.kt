package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
        val preferencesCleanupFailed: Boolean = false,
        val safPreferenceReadFailed: Boolean = false,
        val safEnableFailed: Boolean = false,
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

/** Config import/export decisions; the activity adapter owns lifecycle and pickers. */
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

    /**
     * Runs the configuration import and its legacy-preference cleanup in one configuration
     * transaction. Settings writes, remote-list writes and the import manager reuse this
     * transaction, so no other configuration transaction writer or preference writer can
     * interleave between the import and cleanup.
     *
     * The import itself stays cancellable: cancellation while the import is uncommitted propagates
     * after [ConfigBackupManager] rolls back its staged changes. Once the import returns success,
     * cleanup runs under [NonCancellable] so cancellation cannot skip clearing the legacy
     * preferences, and, when the SAF preference was enabled, enables the SAF remote once. A
     * cleanup commit failure, SAF enable failure, or their cancellation does not roll back an
     * already-committed import; they are reported via
     * [ImportResultDecision.Succeeded.preferencesCleanupFailed] and
     * [ImportResultDecision.Succeeded.safEnableFailed] so callers can warn the user while still
     * refreshing the imported configuration instead of leaving the app on stale state. An
     * unreadable SAF preference skips SAF enablement and is reported via
     * [ImportResultDecision.Succeeded.safPreferenceReadFailed].
     */
    suspend fun runImportTransaction(
        safPreferenceEnabled: () -> Boolean,
        importConfig: suspend () -> ConfigBackupManager.ImportResult,
        clearPreferences: suspend () -> Boolean,
        publishResult: (ImportResultDecision) -> Unit = {},
        enableSaf: suspend () -> Boolean = { true },
    ): ImportResultDecision =
        ConfigFileCoordinator.withTransaction {
            val result = importConfig()
            if (result is ConfigBackupManager.ImportResult.Failure) {
                return@withTransaction afterImport(result, false).also(publishResult)
            }
            // Publish before leaving the transaction context, where cancellation
            // can discard the return value. Only update retained state here.
            withContext(NonCancellable) {
                val safPreference = postCommitStep { safPreferenceEnabled() }
                val cleaned = postCommitStep(clearPreferences)
                val safEnableFailed =
                    safPreference == true && postCommitStep(enableSaf) != true
                afterImport(
                    result,
                    safPreferenceEnabled = safPreference == true,
                    preferencesCleanupFailed = cleaned != true,
                    safPreferenceReadFailed = safPreference == null,
                    safEnableFailed = safEnableFailed,
                ).also(publishResult)
            }
        }

    // After commit, a failed step must neither skip later post-commit work nor report
    // that the import failed. Null distinguishes a failed step from a successful false result.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun postCommitStep(step: suspend () -> Boolean): Boolean? =
        try {
            step()
        } catch (_: CancellationException) {
            null
        } catch (_: Exception) {
            null
        }

    fun afterImport(
        result: ConfigBackupManager.ImportResult,
        safPreferenceEnabled: Boolean,
        preferencesCleanupFailed: Boolean = false,
        safPreferenceReadFailed: Boolean = false,
        safEnableFailed: Boolean = false,
    ): ImportResultDecision =
        when (result) {
            is ConfigBackupManager.ImportResult.Failure -> {
                ImportResultDecision.Failure(importErrorMessageRes(result))
            }

            ConfigBackupManager.ImportResult.Success -> {
                ImportResultDecision.Succeeded(
                    tryEnableSaf = safPreferenceEnabled,
                    clearPreferences = true,
                    preferencesCleanupFailed = preferencesCleanupFailed,
                    safPreferenceReadFailed = safPreferenceReadFailed,
                    safEnableFailed = safEnableFailed,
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
