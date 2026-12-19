package ca.pkay.rcloneexplorer.config

import android.content.Context
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException

@Suppress("LongParameterList")
internal class ConfigBackupRecovery(
    private val appContext: Context,
    private val restoreConfig: (ConfigBackupState) -> Unit,
    private val restoreDatabase: (ConfigBackupState, Context) -> Unit,
    private val restorePreferences: suspend (ConfigBackupState, Context) -> Unit,
    private val restoreSingleConfig: (File, ByteArray?) -> Unit,
    private val beginTransferQuiesce: suspend (Context) -> Boolean,
    private val endTransferQuiesce: (Context) -> Unit,
) {
    fun captureState(configFile: File): ConfigBackupState =
        try {
            ConfigBackupState.capture(configFile, appContext)
        } catch (e: IOException) {
            throw ConfigBackupImportException(ConfigBackupManager.ImportFailure.UNSPECIFIED, e)
        } catch (e: JSONException) {
            throw ConfigBackupImportException(ConfigBackupManager.ImportFailure.UNSPECIFIED, e)
        }

    suspend fun rollbackPreparedImport(
        state: ConfigBackupState,
        configReplaced: Boolean,
        databaseReplaced: Boolean,
        preferencesStarted: Boolean,
    ): Boolean =
        withContext(NonCancellable) {
            rollback(state, configReplaced, databaseReplaced, preferencesStarted)
        }

    fun rollbackFailureMessage(rollbackComplete: Boolean): String =
        if (rollbackComplete) {
            "Configuration import failed; previous state restored"
        } else {
            "Configuration import failed and rollback was incomplete"
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun rollback(
        state: ConfigBackupState,
        configReplaced: Boolean,
        databaseReplaced: Boolean,
        preferencesStarted: Boolean,
    ): Boolean {
        var complete = true
        if (configReplaced) {
            try {
                restoreConfig(state)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore rclone configuration", e)
            }
        }
        if (databaseReplaced) {
            try {
                restoreDatabase(state, appContext)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore database after failed import", e)
            }
        }
        if (preferencesStarted) {
            try {
                restorePreferences(state, appContext)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore preferences after failed import", e)
            }
        }
        // Only clear the crash-recovery marker and restore the captured
        // generation once every live-state restore succeeded. If any restore
        // failed, leave the pending marker in place so recovery advances to the
        // attempted import generation and rejects old-generation work instead of
        // exposing imported state under the previous generation.
        if (complete) {
            try {
                state.restoreGeneration(appContext)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore configuration generation after failed import", e)
            }
        } else {
            FLog.e(TAG, "Configuration rollback incomplete; keeping pending generation marker for fail-closed recovery")
        }
        return complete
    }

    @Suppress("TooGenericExceptionCaught")
    fun rollbackSingleConfig(
        configFile: File,
        configSnapshot: ByteArray?,
        previousGeneration: Long,
        restoreConfig: Boolean,
    ): Boolean {
        var complete = true
        if (restoreConfig) {
            try {
                restoreSingleConfig(configFile, configSnapshot)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore configuration after failed single config import", e)
            }
        }
        if (complete) {
            try {
                ConfigurationGeneration.restore(appContext, previousGeneration)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore configuration generation after failed import", e)
            }
        } else {
            FLog.e(TAG, "Single config rollback incomplete; keeping pending generation marker for fail-closed recovery")
        }
        return complete
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun beginQuiesceForImport(): Boolean =
        try {
            beginTransferQuiesce(appContext).also { quiesced ->
                if (!quiesced) {
                    FLog.e(TAG, "Unable to quiesce active transfers; aborting configuration import")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to quiesce active transfers; aborting configuration import", e)
            false
        }

    @Suppress("TooGenericExceptionCaught")
    fun endQuiesceForImport() {
        try {
            endTransferQuiesce(appContext)
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to release configuration import transfer quiesce", e)
        }
    }

    private companion object {
        const val TAG = "ConfigBackupManager"
    }
}
