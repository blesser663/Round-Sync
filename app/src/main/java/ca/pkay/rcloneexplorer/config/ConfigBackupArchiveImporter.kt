package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.Rclone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

internal data class PreparedConfigBackup(
    val configFile: File,
    val databaseJson: String,
    val preferencesJson: String,
)

internal class ConfigBackupArchiveImporter(
    private val rclone: Rclone,
    private val fileOperations: ConfigBackupFileOperations,
) {
    suspend fun validateArchive(archive: File) {
        try {
            ConfigFileCoordinator.runInterruptibleIo {
                ZipFile(archive).use { }
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw ConfigBackupImportException(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF, e)
        }
    }

    suspend fun prepare(
        archive: File,
        stagingDir: File,
    ): PreparedConfigBackup {
        val config =
            extractEntry(
                archive,
                "rclone.conf",
                stagingDir,
                ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF,
            )
        requireValid(
            rclone.configuration.isValidConfigCancellable(config.absolutePath),
            ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF,
        )
        val database =
            extractEntry(
                archive,
                "rcx.json",
                stagingDir,
                ConfigBackupManager.ImportFailure.ZIP_NO_JSON,
            )
        val databaseJson = readStagedText(database, ConfigBackupManager.ImportFailure.ZIP_NO_JSON)
        requireValid(
            ConfigBackupValidator.isDatabaseValid(databaseJson),
            ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
        )
        val preferences =
            extractEntry(
                archive,
                "rcx.prefs",
                stagingDir,
                ConfigBackupManager.ImportFailure.ZIP_NO_JSON,
            )
        val preferencesJson = readStagedText(preferences, ConfigBackupManager.ImportFailure.ZIP_NO_JSON)
        requireValid(
            ConfigBackupValidator.arePreferencesValid(preferencesJson),
            ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
        )
        return PreparedConfigBackup(config, databaseJson, preferencesJson)
    }

    private fun requireValid(
        condition: Boolean,
        failure: ConfigBackupManager.ImportFailure,
    ) {
        if (!condition) {
            throw ConfigBackupImportException(failure)
        }
    }

    // Extraction and reading operate on staged files; map file-system permission failures
    // together with I/O errors to the specific archive reason, while cancellation and unexpected
    // runtime failures still propagate to the top-level import boundary.
    private suspend fun <T> mapEntryFailure(
        failure: ConfigBackupManager.ImportFailure,
        block: suspend () -> T,
    ): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw ConfigBackupImportException(failure, e)
        } catch (e: SecurityException) {
            currentCoroutineContext().ensureActive()
            throw ConfigBackupImportException(failure, e)
        }

    private suspend fun extractEntry(
        archive: File,
        entryName: String,
        stagingDir: File,
        failure: ConfigBackupManager.ImportFailure,
    ): File {
        val target = File(stagingDir, entryName)
        val extracted =
            mapEntryFailure(failure) {
                fileOperations.extractZipEntry(archive, entryName, target)
            }
        return extracted ?: throw ConfigBackupImportException(failure)
    }

    private suspend fun readStagedText(
        file: File,
        failure: ConfigBackupManager.ImportFailure,
    ): String = mapEntryFailure(failure) { fileOperations.readText(file) }
}
