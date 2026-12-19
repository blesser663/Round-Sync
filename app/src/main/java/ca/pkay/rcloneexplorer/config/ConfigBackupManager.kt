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
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.ProcessOwnership
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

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
        ConfigurationImportWorkCoordinator().reconcileAfterSuccessfulImport(target, previousTriggerIds)
    },
    private val beginImportGeneration: (Context, Long) -> Long = { target, previousGeneration ->
        ConfigurationGeneration.beginImport(target, previousGeneration)
    },
    private val completeImportGeneration: (Context) -> Long = { target ->
        ConfigurationGeneration.completeImport(target)
    },
    private val cancelSyncWork: (Context) -> Unit = { target ->
        SyncManager(target).cancel()
        EphemeralTaskManager(target).cancel()
    },
    restoreConfig: (ConfigBackupState) -> Unit = { state ->
        state.restoreConfig()
    },
    restoreDatabase: (ConfigBackupState, Context) -> Unit = { state, target ->
        state.restoreDatabase(target)
    },
    restorePreferences: suspend (ConfigBackupState, Context) -> Unit = { state, target ->
        state.restorePreferences(target)
    },
    restoreSingleConfig: (File, ByteArray?) -> Unit = { file, snapshot ->
        ConfigBackupState.restoreConfigFile(file, snapshot)
    },
    beginTransferQuiesce: suspend (Context) -> Boolean = { _ ->
        ProcessOwnership.registry.beginQuiesce()
    },
    endTransferQuiesce: (Context) -> Unit = { _ ->
        ProcessOwnership.registry.endQuiesce()
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val sourceStager = ConfigBackupSourceStager(contentResolver, appContext.cacheDir)
    private val archiveImporter = ConfigBackupArchiveImporter(rclone, fileOperations)
    private val recovery =
        ConfigBackupRecovery(
            appContext = appContext,
            restoreConfig = restoreConfig,
            restoreDatabase = restoreDatabase,
            restorePreferences = restorePreferences,
            restoreSingleConfig = restoreSingleConfig,
            beginTransferQuiesce = beginTransferQuiesce,
            endTransferQuiesce = endTransferQuiesce,
        )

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

    suspend fun import(uri: Uri): ImportResult {
        var rollbackFailure: ImportResult.Failure? = null
        return try {
            withContext(ioDispatcher) {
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
        val zipHint = ConfigBackupSourceInspector.zipHintOrSuffix(contentResolver, uri)
        val source =
            try {
                sourceStager.stage(uri)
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
            if (zipHint || ConfigBackupSourceInspector.hasZipMagic(source)) {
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
        withContext(ioDispatcher) {
            ConfigFileCoordinator.withTransaction {
                rclone.exportConfigFileCancellable(uri)
            }
        }

    @Suppress("TooGenericExceptionCaught", "LongMethod", "ThrowsCount")
    private suspend fun importSingleConfig(source: File): ImportResult {
        val importContext = currentCoroutineContext()
        importContext.ensureActive()
        // Validation runs native rclone against the private staged source file;
        // it must not hold the generation gate or serialize unrelated writes.
        if (!rclone.configuration.isValidConfigCancellable(source.absolutePath)) {
            return ImportResult.Failure(ImportFailure.RCLONE_CONF_NOT_VALID)
        }
        importContext.ensureActive()
        return ConfigFileCoordinator.withTransaction {
            ConfigurationGenerationGate.withLock {
                ConfigurationGeneration.recoverPending(appContext)
                if (!recovery.beginQuiesceForImport()) {
                    return@withLock ImportResult.Failure(ImportFailure.UNSPECIFIED)
                }
                try {
                    val configFile = rclone.configuration.configFile()
                    val configSnapshot = ConfigBackupState.captureConfig(configFile)
                    val previousGeneration = ConfigurationGeneration.current(appContext)
                    try {
                        importContext.ensureActive()
                        beginImportGeneration(appContext, previousGeneration)
                        importContext.ensureActive()
                        rclone.configuration.importValidatedStagedConfigCancellable(source) {
                            importContext.ensureActive()
                        }
                    } catch (e: CancellationException) {
                        val rollbackComplete =
                            withContext(NonCancellable) {
                                recovery.rollbackSingleConfig(
                                    configFile = configFile,
                                    configSnapshot = configSnapshot,
                                    previousGeneration = previousGeneration,
                                    restoreConfig = false,
                                )
                            }
                        if (!rollbackComplete) {
                            return@withLock ImportResult.Failure(
                                ImportFailure.UNSPECIFIED,
                                rollbackFailed = true,
                            )
                        }
                        throw e
                    } catch (e: Exception) {
                        val rollbackComplete =
                            withContext(NonCancellable) {
                                recovery.rollbackSingleConfig(
                                    configFile = configFile,
                                    configSnapshot = configSnapshot,
                                    previousGeneration = previousGeneration,
                                    restoreConfig = false,
                                )
                            }
                        if (!rollbackComplete) {
                            return@withLock ImportResult.Failure(
                                ImportFailure.UNSPECIFIED,
                                rollbackFailed = true,
                            )
                        }
                        // Preserve the existing mapping of replacement failures to
                        // RCLONE_CONF_NOT_VALID at the top-level import boundary.
                        throw e
                    }
                    try {
                        importContext.ensureActive()
                        withContext(NonCancellable) {
                            ConfigurationImportWorkCoordinator.completeImportAndCancelSyncWork(
                                context = appContext,
                                completeGeneration = { completeImportGeneration(appContext) },
                                cancelSyncWork = cancelSyncWork,
                            )
                        }
                    } catch (e: CancellationException) {
                        val rollbackComplete =
                            withContext(NonCancellable) {
                                recovery.rollbackSingleConfig(
                                    configFile = configFile,
                                    configSnapshot = configSnapshot,
                                    previousGeneration = previousGeneration,
                                    restoreConfig = true,
                                )
                            }
                        if (!rollbackComplete) {
                            return@withLock ImportResult.Failure(
                                ImportFailure.UNSPECIFIED,
                                rollbackFailed = true,
                            )
                        }
                        throw e
                    } catch (e: Exception) {
                        val rollbackComplete =
                            withContext(NonCancellable) {
                                recovery.rollbackSingleConfig(
                                    configFile = configFile,
                                    configSnapshot = configSnapshot,
                                    previousGeneration = previousGeneration,
                                    restoreConfig = true,
                                )
                            }
                        FLog.e(TAG, "Unable to commit single config import generation", e)
                        return@withLock ImportResult.Failure(
                            ImportFailure.UNSPECIFIED,
                            rollbackFailed = !rollbackComplete,
                        )
                    }
                    withContext(NonCancellable) {
                        runSuccessfulImportWork(emptyList())
                    }
                    ImportResult.Success
                } finally {
                    recovery.endQuiesceForImport()
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun importZip(archive: File): ImportResult {
        val stagingDir = File(appContext.filesDir, "backup-import-${UUID.randomUUID()}")
        return try {
            if (!stagingDir.mkdirs()) {
                throw ConfigBackupImportException(ImportFailure.UNSPECIFIED)
            }
            archiveImporter.validateArchive(archive)
            val prepared = archiveImporter.prepare(archive, stagingDir)
            commitPreparedImport(prepared)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ConfigBackupImportException) {
            currentCoroutineContext().ensureActive()
            ImportResult.Failure(e.reason)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            FLog.e(TAG, "Unable to stage configuration backup", e)
            ImportResult.Failure(ConfigBackupFailureRules.reason(e))
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private suspend fun commitPreparedImport(prepared: PreparedConfigBackup): ImportResult {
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
    private suspend fun commitPreparedImportLocked(prepared: PreparedConfigBackup): ImportResult =
        ConfigurationGenerationGate.withLock {
            ConfigurationGeneration.recoverPending(appContext)
            if (!recovery.beginQuiesceForImport()) {
                return@withLock ImportResult.Failure(ImportFailure.UNSPECIFIED)
            }
            try {
                val configFile = rclone.configuration.configFile()
                val state = recovery.captureState(configFile)
                var configReplaced = false
                var databaseReplaced = false
                var preferencesStarted = false
                try {
                    // Mark a stage as attempted before invoking it so partial writes always trigger rollback.
                    currentCoroutineContext().ensureActive()
                    beginImportGeneration(appContext, state.previousGeneration())
                    currentCoroutineContext().ensureActive()
                    configReplaced = true
                    fileOperations.configReplacer(prepared.configFile)
                    currentCoroutineContext().ensureActive()
                    databaseReplaced = true
                    databaseImporter(prepared.databaseJson, appContext)
                    currentCoroutineContext().ensureActive()
                    preferencesStarted = true
                    preferencesImporter(prepared.preferencesJson, appContext)
                    currentCoroutineContext().ensureActive()
                    completeImportWork()
                } catch (e: CancellationException) {
                    val rollbackComplete =
                        recovery.rollbackPreparedImport(
                            state,
                            configReplaced,
                            databaseReplaced,
                            preferencesStarted,
                        )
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
                        recovery.rollbackPreparedImport(
                            state,
                            configReplaced,
                            databaseReplaced,
                            preferencesStarted,
                        )
                    FLog.e(TAG, recovery.rollbackFailureMessage(rollbackComplete), e)
                    return@withLock ImportResult.Failure(
                        ConfigBackupFailureRules.reason(e),
                        rollbackFailed = !rollbackComplete,
                    )
                }
                runSuccessfulImportWork(state.previousTriggerIds())
                ImportResult.Success
            } finally {
                recovery.endQuiesceForImport()
            }
        }

    private suspend fun completeImportWork() {
        withContext(NonCancellable) {
            ConfigurationImportWorkCoordinator.completeImportAndCancelSyncWork(
                context = appContext,
                completeGeneration = { completeImportGeneration(appContext) },
                cancelSyncWork = cancelSyncWork,
            )
        }
    }

    private suspend fun runSuccessfulImportWork(previousTriggerIds: Collection<Long>) {
        withContext(NonCancellable) {
            try {
                successfulImportWork(appContext, previousTriggerIds)
            } catch (e: Exception) {
                FLog.e(TAG, "Unable to reconcile background work after configuration import", e)
            }
        }
    }

    private companion object {
        const val TAG = "ConfigBackupManager"
    }
}
