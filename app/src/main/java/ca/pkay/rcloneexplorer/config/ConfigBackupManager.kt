@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.config

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Imports and exports configuration ZIP backups away from the UI layer. */
internal class ConfigBackupManager(
    context: Context,
    private val rclone: Rclone,
    private val contentResolver: ContentResolver = context.applicationContext.contentResolver,
    private val databaseImporter: (String, Context) -> Unit = { json, target ->
        Importer.importJson(json, target)
    },
    private val preferencesImporter: suspend (String, Context) -> Unit = { json, target ->
        SharedPreferencesBackup.importJson(json, target)
    },
) {
    private val appContext = context.applicationContext

    enum class ImportFailure {
        UNSPECIFIED,
        RCLONE_CONF_NOT_VALID,
        ZIP_MISSING_CONF,
        ZIP_INVALID_CONF,
        ZIP_NO_JSON,
        ZIP_INVALID_JSON,
    }

    sealed class ImportResult {
        object Success : ImportResult()

        data class Failure(
            val reason: ImportFailure,
            val rollbackFailed: Boolean = false,
        ) : ImportResult()
    }

    private data class PreparedBackup(
        val configFile: File,
        val databaseJson: String,
        val preferencesJson: String,
    )

    private class ImportFailureException(
        val reason: ImportFailure,
        cause: Throwable? = null,
    ) : Exception(cause)

    suspend fun import(uri: Uri): ImportResult =
        withContext(Dispatchers.IO) {
            if (contentResolver.getType(uri) == "application/zip") {
                importZip(uri)
            } else {
                importSingleConfig(uri)
            }
        }

    suspend fun export(uri: Uri) =
        withContext(Dispatchers.IO) {
            rclone.exportConfigFile(uri)
        }

    private fun importSingleConfig(uri: Uri): ImportResult =
        try {
            if (rclone.copyConfigFile(uri)) {
                ImportResult.Success
            } else {
                ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
            }
        } catch (e: IOException) {
            FLog.e(TAG, "Unable to import rclone configuration", e)
            ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun importZip(uri: Uri): ImportResult {
        val stagingDir = File(appContext.filesDir, "backup-import-${UUID.randomUUID()}")
        return try {
            if (!stagingDir.mkdirs()) {
                throw ImportFailureException(ImportFailure.UNSPECIFIED)
            }
            val prepared = prepareZipImport(uri, stagingDir)
            commitPreparedImport(prepared)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImportFailureException) {
            ImportResult.Failure(e.reason)
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to stage configuration backup", e)
            ImportResult.Failure(failureReason(e))
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun prepareZipImport(
        uri: Uri,
        stagingDir: File,
    ): PreparedBackup {
        val config = extractEntry(uri, "rclone.conf", stagingDir, ImportFailure.ZIP_MISSING_CONF)
        requireValid(rclone.isValidConfig(config.absolutePath), ImportFailure.ZIP_INVALID_CONF)
        val database = extractEntry(uri, "rcx.json", stagingDir, ImportFailure.ZIP_NO_JSON)
        val databaseJson = readStagedText(database, ImportFailure.ZIP_NO_JSON)
        requireValid(ConfigBackupValidator.isDatabaseValid(databaseJson), ImportFailure.ZIP_INVALID_JSON)
        val preferences = extractEntry(uri, "rcx.prefs", stagingDir, ImportFailure.ZIP_NO_JSON)
        val preferencesJson = readStagedText(preferences, ImportFailure.ZIP_NO_JSON)
        requireValid(ConfigBackupValidator.arePreferencesValid(preferencesJson), ImportFailure.ZIP_INVALID_JSON)
        return PreparedBackup(config, databaseJson, preferencesJson)
    }

    private fun requireValid(
        condition: Boolean,
        failure: ImportFailure,
    ) {
        if (!condition) {
            throw ImportFailureException(failure)
        }
    }

    private fun extractEntry(
        uri: Uri,
        entryName: String,
        stagingDir: File,
        failure: ImportFailure,
    ): File {
        val target = File(stagingDir, entryName)
        val extracted =
            try {
                rclone.getFileFromZip(uri, entryName, target)
            } catch (e: IOException) {
                throw ImportFailureException(failure, e)
            }
        return extracted ?: throw ImportFailureException(failure)
    }

    private fun readStagedText(
        file: File,
        failure: ImportFailure,
    ): String =
        try {
            file.readText(StandardCharsets.UTF_8)
        } catch (e: IOException) {
            throw ImportFailureException(failure, e)
        }

    @Suppress("TooGenericExceptionCaught", "InstanceOfCheckForException")
    private suspend fun commitPreparedImport(prepared: PreparedBackup): ImportResult {
        val configFile = rclone.configuration.configFile()
        val state = captureState(configFile)
        var configReplaced = false
        var databaseReplaced = false
        var preferencesStarted = false
        return try {
            // Mark a stage as attempted before invoking it so partial writes always trigger rollback.
            configReplaced = true
            rclone.configuration.replaceConfigFile(prepared.configFile)
            databaseReplaced = true
            databaseImporter(prepared.databaseJson, appContext)
            preferencesStarted = true
            preferencesImporter(prepared.preferencesJson, appContext)
            ImportResult.Success
        } catch (e: Exception) {
            val rollbackComplete =
                withContext(NonCancellable) {
                    rollback(state, configReplaced, databaseReplaced, preferencesStarted)
                }
            if (e is CancellationException) {
                if (!rollbackComplete) {
                    FLog.e(TAG, "Configuration import cancelled and rollback incomplete", e)
                }
                throw e
            }
            val message =
                if (rollbackComplete) {
                    "Configuration import failed; previous state restored"
                } else {
                    "Configuration import failed and rollback was incomplete"
                }
            FLog.e(TAG, message, e)
            ImportResult.Failure(failureReason(e), rollbackFailed = !rollbackComplete)
        }
    }

    private fun captureState(configFile: File): ConfigBackupState =
        try {
            ConfigBackupState.capture(configFile, appContext)
        } catch (e: IOException) {
            throw ImportFailureException(ImportFailure.UNSPECIFIED, e)
        } catch (e: JSONException) {
            throw ImportFailureException(ImportFailure.UNSPECIFIED, e)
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
                state.restoreConfig()
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore rclone configuration", e)
            }
        }
        if (databaseReplaced) {
            try {
                state.restoreDatabase(appContext)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore database after failed import", e)
            }
        }
        if (preferencesStarted) {
            try {
                state.restorePreferences(appContext)
            } catch (e: Exception) {
                complete = false
                FLog.e(TAG, "Unable to restore preferences after failed import", e)
            }
        }
        return complete
    }

    private fun failureReason(error: Exception): ImportFailure =
        when (error) {
            is JSONException, is IllegalArgumentException -> ImportFailure.ZIP_INVALID_JSON
            else -> ImportFailure.UNSPECIFIED
        }

    private companion object {
        const val TAG = "ConfigBackupManager"
    }
}
