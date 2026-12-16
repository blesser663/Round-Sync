@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.config

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipFile

internal class ConfigBackupFileOperations(
    val configReplacer: (File) -> Unit,
    val extractZipEntry: suspend (File, String, File) -> File?,
    val readText: suspend (File) -> String = { file ->
        ConfigFileCoordinator.readTextCancellable(file)
    },
)

/** Imports and exports configuration ZIP backups away from the UI layer. */
@Suppress("LongParameterList")
internal class ConfigBackupManager(
    context: Context,
    private val rclone: Rclone,
    private val contentResolver: ContentResolver = context.applicationContext.contentResolver,
    // Generation advances only after config, database and preferences all commit,
    // so a failed import never exposes an unexpected transient generation.
    private val databaseImporter: (String, Context) -> Unit = { json, target ->
        Importer.importJsonForRollback(json, target)
    },
    private val preferencesImporter: suspend (String, Context) -> Unit = { json, target ->
        SharedPreferencesBackup.importJson(json, target)
    },
    private val fileOperations: ConfigBackupFileOperations =
        ConfigBackupFileOperations(
            configReplacer = { staged -> rclone.configuration.replaceConfigFile(staged) },
            extractZipEntry = { archive, entryName, target ->
                rclone.configuration.extractZipEntryCancellable(archive, entryName, target)
            },
        ),
    private val successfulImportWork: suspend (Context, Collection<Long>) -> Unit = { target, previousTriggerIds ->
        ConfigurationImportWorkCoordinator().afterSuccessfulImport(target, previousTriggerIds)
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

    suspend fun import(uri: Uri): ImportResult {
        var rollbackFailure: ImportResult.Failure? = null
        return try {
            withContext(Dispatchers.IO) {
                importOnIo(uri).also { result ->
                    if (result is ImportResult.Failure && result.rollbackFailed) {
                        rollbackFailure = result
                    }
                }
            }
        } catch (e: CancellationException) {
            // A cancelled dispatcher boundary must not discard an explicit incomplete-rollback
            // failure; callers need to surface it instead of resetting to idle.
            rollbackFailure?.let { return it }
            throw e
        }
    }

    // The UI transaction already runs on IO. Returning a committed result through
    // another dispatcher boundary could lose it before legacy cleanup starts.
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun importOnIo(uri: Uri): ImportResult {
        val zipHint = zipHintOrSuffix(uri)
        val source =
            try {
                stageSource(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                FLog.e(TAG, "Unable to read configuration source", e)
                return ImportResult.Failure(
                    if (zipHint) ImportFailure.ZIP_MISSING_CONF else ImportFailure.RCLONE_CONF_NOT_VALID,
                )
            }
        return try {
            currentCoroutineContext().ensureActive()
            if (zipHint || hasZipMagic(source)) {
                importZip(source)
            } else {
                importSingleConfig(source)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "Unable to import configuration backup", e)
            ImportResult.Failure(
                if (zipHint) ImportFailure.ZIP_MISSING_CONF else ImportFailure.RCLONE_CONF_NOT_VALID,
            )
        } finally {
            source.delete()
        }
    }

    suspend fun export(uri: Uri) =
        withContext(Dispatchers.IO) {
            ConfigFileCoordinator.withTransaction {
                rclone.exportConfigFile(uri)
            }
        }

    private suspend fun stageSource(uri: Uri): File {
        currentCoroutineContext().ensureActive()
        val source = File.createTempFile("rclone-backup-source-", ".tmp", appContext.cacheDir)
        var staged = false
        try {
            val input =
                ConfigFileCoordinator.openInterruptibleIo {
                    contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open configuration source")
                }
            input.use { stream ->
                ConfigFileCoordinator.copyStreamCancellable(stream, source)
            }
            staged = true
        } finally {
            if (!staged) {
                source.delete()
            }
        }
        return source
    }

    @Suppress("TooGenericExceptionCaught")
    private fun zipHintOrSuffix(uri: Uri): Boolean {
        val zipSuffix = hasZipSuffix(uri)
        return try {
            hasZipHint(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            FLog.w(TAG, "Unable to query MIME type; using URI hint", e)
            zipSuffix
        }
    }

    private fun hasZipHint(uri: Uri): Boolean {
        val mimeType = contentResolver.getType(uri)?.lowercase().orEmpty()
        return mimeType.contains("zip") || hasZipSuffix(uri)
    }

    private fun hasZipSuffix(uri: Uri): Boolean = uri.lastPathSegment?.endsWith(".zip", ignoreCase = true) == true

    private suspend fun hasZipMagic(source: File): Boolean {
        val header = ByteArray(4)
        val count =
            source.inputStream().use { input ->
                ConfigFileCoordinator.runInterruptibleIo { input.read(header) }
            }
        return count >= 4 && isZipMagic(header)
    }

    private fun isZipMagic(header: ByteArray): Boolean =
        header[0] == 'P'.code.toByte() &&
            header[1] == 'K'.code.toByte() &&
            isZipSignature(header[2].toInt(), header[3].toInt())

    private fun isZipSignature(
        third: Int,
        fourth: Int,
    ): Boolean =
        (third == 3 && fourth == 4) ||
            (third == 5 && fourth == 6) ||
            (third == 7 && fourth == 8)

    @Suppress("TooGenericExceptionCaught")
    private suspend fun importSingleConfig(source: File): ImportResult =
        ConfigFileCoordinator.withTransaction {
            val importContext = currentCoroutineContext()
            ConfigurationGenerationGate.withLock {
                val configFile = rclone.configuration.configFile()
                val configSnapshot = ConfigBackupState.captureConfig(configFile)
                val imported =
                    rclone.configuration.importStagedConfigCancellable(source) { importContext.ensureActive() }
                if (!imported) {
                    return@withLock ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
                }
                try {
                    ConfigurationGeneration.advance(appContext)
                } catch (e: IOException) {
                    val rollbackComplete =
                        try {
                            ConfigBackupState.restoreConfigFile(configFile, configSnapshot)
                            true
                        } catch (restoreError: Exception) {
                            FLog.e(TAG, "Unable to restore config after generation failure", restoreError)
                            false
                        }
                    FLog.e(TAG, "Unable to advance configuration generation after single config import", e)
                    return@withLock ImportResult.Failure(ImportFailure.UNSPECIFIED, rollbackFailed = !rollbackComplete)
                }
                withContext(NonCancellable) {
                    runSuccessfulImportWork(emptyList())
                }
                ImportResult.Success
            }
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun importZip(archive: File): ImportResult {
        val stagingDir = File(appContext.filesDir, "backup-import-${UUID.randomUUID()}")
        return try {
            if (!stagingDir.mkdirs()) {
                throw ImportFailureException(ImportFailure.UNSPECIFIED)
            }
            validateZipArchive(archive)
            val prepared = prepareZipImport(archive, stagingDir)
            commitPreparedImport(prepared)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImportFailureException) {
            currentCoroutineContext().ensureActive()
            ImportResult.Failure(e.reason)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "Unable to stage configuration backup", e)
            ImportResult.Failure(failureReason(e))
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private suspend fun validateZipArchive(archive: File) {
        try {
            ConfigFileCoordinator.runInterruptibleIo {
                ZipFile(archive).use { }
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw ImportFailureException(ImportFailure.ZIP_MISSING_CONF, e)
        }
    }

    private suspend fun prepareZipImport(
        archive: File,
        stagingDir: File,
    ): PreparedBackup {
        val config = extractEntry(archive, "rclone.conf", stagingDir, ImportFailure.ZIP_MISSING_CONF)
        requireValid(
            rclone.configuration.isValidConfigCancellable(config.absolutePath),
            ImportFailure.ZIP_INVALID_CONF,
        )
        val database = extractEntry(archive, "rcx.json", stagingDir, ImportFailure.ZIP_NO_JSON)
        val databaseJson = readStagedText(database, ImportFailure.ZIP_NO_JSON)
        requireValid(ConfigBackupValidator.isDatabaseValid(databaseJson), ImportFailure.ZIP_INVALID_JSON)
        val preferences = extractEntry(archive, "rcx.prefs", stagingDir, ImportFailure.ZIP_NO_JSON)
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

    // Extraction and reading operate on staged files; map file-system permission failures
    // together with I/O errors to the specific archive reason, while cancellation and unexpected
    // runtime failures still propagate to the top-level import boundary.
    private suspend fun <T> mapEntryFailure(
        failure: ImportFailure,
        block: suspend () -> T,
    ): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw ImportFailureException(failure, e)
        } catch (e: SecurityException) {
            currentCoroutineContext().ensureActive()
            throw ImportFailureException(failure, e)
        }

    private suspend fun extractEntry(
        archive: File,
        entryName: String,
        stagingDir: File,
        failure: ImportFailure,
    ): File {
        val target = File(stagingDir, entryName)
        val extracted =
            mapEntryFailure(failure) {
                fileOperations.extractZipEntry(archive, entryName, target)
            }
        return extracted ?: throw ImportFailureException(failure)
    }

    private suspend fun readStagedText(
        file: File,
        failure: ImportFailure,
    ): String = mapEntryFailure(failure) { fileOperations.readText(file) }

    private suspend fun commitPreparedImport(prepared: PreparedBackup): ImportResult {
        var rollbackFailure: ImportResult.Failure? = null
        return try {
            ConfigFileCoordinator.withTransaction {
                commitPreparedImportLocked(prepared).also { result ->
                    if (result is ImportResult.Failure && result.rollbackFailed) {
                        rollbackFailure = result
                    }
                }
            }
        } catch (e: CancellationException) {
            // Leaving the transaction context can apply prompt cancellation and discard the
            // incomplete-rollback result returned by commitPreparedImportLocked.
            rollbackFailure?.let { return it }
            throw e
        }
    }

    // Rollback must cover any failure from the pluggable config, database, or preferences
    // importers, including unchecked database/provider exceptions.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun commitPreparedImportLocked(prepared: PreparedBackup): ImportResult =
        ConfigurationGenerationGate.withLock {
            val configFile = rclone.configuration.configFile()
            val state = captureState(configFile)
            var configReplaced = false
            var databaseReplaced = false
            var preferencesStarted = false
            try {
                // Mark a stage as attempted before invoking it so partial writes always trigger rollback.
                currentCoroutineContext().ensureActive()
                configReplaced = true
                fileOperations.configReplacer(prepared.configFile)
                currentCoroutineContext().ensureActive()
                databaseReplaced = true
                databaseImporter(prepared.databaseJson, appContext)
                currentCoroutineContext().ensureActive()
                preferencesStarted = true
                preferencesImporter(prepared.preferencesJson, appContext)
                ConfigurationGeneration.ensureAdvancedFrom(appContext, state.previousGeneration())
            } catch (e: CancellationException) {
                val rollbackComplete =
                    withContext(NonCancellable) {
                        rollback(state, configReplaced, databaseReplaced, preferencesStarted)
                    }
                if (!rollbackComplete) {
                    // Cancellation cannot hide partial live-state changes behind a reset Idle UI.
                    // Report an explicit rollback failure so callers can warn while preserving the
                    // cancellation state of the originating coroutine.
                    FLog.e(TAG, "Configuration import cancelled and rollback incomplete", e)
                    return@withLock ImportResult.Failure(ImportFailure.UNSPECIFIED, rollbackFailed = true)
                }
                throw e
            } catch (e: Exception) {
                val rollbackComplete =
                    withContext(NonCancellable) {
                        rollback(state, configReplaced, databaseReplaced, preferencesStarted)
                    }
                val message =
                    if (rollbackComplete) {
                        "Configuration import failed; previous state restored"
                    } else {
                        "Configuration import failed and rollback was incomplete"
                    }
                FLog.e(TAG, message, e)
                return@withLock ImportResult.Failure(failureReason(e), rollbackFailed = !rollbackComplete)
            }
            withContext(NonCancellable) {
                runSuccessfulImportWork(state.previousTriggerIds())
            }
            ImportResult.Success
        }

    private suspend fun runSuccessfulImportWork(previousTriggerIds: Collection<Long>) {
        try {
            successfulImportWork(appContext, previousTriggerIds)
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to reconcile background work after configuration import", e)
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
            val databaseRestored =
                try {
                    state.restoreDatabase(appContext)
                    true
                } catch (e: Exception) {
                    complete = false
                    FLog.e(TAG, "Unable to restore database after failed import", e)
                    false
                }
            if (databaseRestored) {
                try {
                    state.restoreGeneration(appContext)
                } catch (e: Exception) {
                    complete = false
                    FLog.e(TAG, "Unable to restore configuration generation after failed import", e)
                }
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
