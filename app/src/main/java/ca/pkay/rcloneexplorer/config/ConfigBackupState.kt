package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import java.io.File
import java.io.IOException

/** Snapshot of live configuration, database, and preferences used for rollback. */
internal class ConfigBackupState private constructor(
    private val configFile: File,
    private val configSnapshot: ByteArray?,
    private val databaseJson: String,
    private val preferencesSnapshot: Map<String, *>,
) {
    fun restoreConfig() {
        ConfigFileCoordinator.withFileLock {
            val snapshot = configSnapshot
            if (snapshot == null) {
                if (configFile.exists() && !configFile.delete()) {
                    restoreConfigFailure("Unable to remove imported configuration")
                }
                return@withFileLock
            }
            val parent = configFile.parentFile ?: restoreConfigFailure("Configuration directory is missing")
            if (!parent.exists() && !parent.mkdirs()) {
                restoreConfigFailure("Unable to create configuration directory")
            }
            val temp = File.createTempFile("${configFile.name}.restore-", ".tmp", parent)
            try {
                ConfigFileCoordinator.writeBytes(temp, snapshot)
                ConfigFileCoordinator.replaceFile(temp, configFile)
            } finally {
                if (temp.exists()) {
                    temp.delete()
                }
            }
        }
    }

    private fun restoreConfigFailure(message: String): Nothing = throw IOException(message)

    fun restoreDatabase(context: Context) {
        Importer.importJson(databaseJson, context)
    }

    suspend fun restorePreferences(context: Context) {
        SettingsStore(context).restoreLegacySnapshot(preferencesSnapshot)
    }

    companion object {
        fun capture(
            configFile: File,
            context: Context,
        ): ConfigBackupState {
            val configSnapshot =
                ConfigFileCoordinator.withFileLock {
                    if (configFile.exists()) configFile.readBytes() else null
                }
            val databaseJson = Exporter.create(context)
            val preferences = PreferenceManager.getDefaultSharedPreferences(context)
            val preferencesSnapshot =
                preferences.all.mapValues { (_, value) ->
                    if (value is Set<*>) value.filterIsInstance<String>().toSet() else value
                }
            return ConfigBackupState(
                configFile = configFile,
                configSnapshot = configSnapshot,
                databaseJson = databaseJson,
                preferencesSnapshot = preferencesSnapshot,
            )
        }
    }
}
