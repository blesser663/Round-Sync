package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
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
        val snapshot = configSnapshot
        if (snapshot == null) {
            if (configFile.exists() && !configFile.delete()) {
                throw IOException("Unable to remove imported configuration")
            }
            return
        }
        configFile.writeBytes(snapshot)
    }

    fun restoreDatabase(context: Context) {
        Importer.importJson(databaseJson, context)
    }

    fun restorePreferences(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val editor = preferences.edit().clear()
        preferencesSnapshot.forEach { (key, value) -> putPreference(editor, key, value) }
        if (!editor.commit()) {
            throw IOException("Unable to restore preferences")
        }
    }

    private fun putPreference(
        editor: SharedPreferences.Editor,
        key: String,
        value: Any?,
    ) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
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
