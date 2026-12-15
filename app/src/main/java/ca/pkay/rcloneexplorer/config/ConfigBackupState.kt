package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Snapshot of live configuration, database, and preferences used for rollback. */
internal class ConfigBackupState private constructor(
    private val configFile: File,
    private val configSnapshot: ByteArray?,
    private val databaseJson: String,
    private val preferencesSnapshot: Map<String, *>,
) {
    fun restoreConfig() {
        val snapshot = configSnapshot
        if (snapshot == null) {
            if (configFile.exists() && !configFile.delete()) {
                restoreConfigFailure("Unable to remove imported configuration")
            }
            return
        }
        val parent = configFile.parentFile ?: restoreConfigFailure("Configuration directory is missing")
        val temp = File.createTempFile("${configFile.name}.restore-", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(snapshot)
                output.fd.sync()
            }
            if (!temp.renameTo(configFile)) {
                restoreConfigFailure("Unable to restore rclone configuration")
            }
        } finally {
            if (temp.exists()) {
                temp.delete()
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
            val configSnapshot = if (configFile.exists()) configFile.readBytes() else null
            val databaseJson = Exporter.create(context)
            val preferences = PreferenceManager.getDefaultSharedPreferences(context)
            return ConfigBackupState(
                configFile = configFile,
                configSnapshot = configSnapshot,
                databaseJson = databaseJson,
                preferencesSnapshot = preferences.all.toMap(),
            )
        }
    }
}
