package ca.pkay.rcloneexplorer.config

import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import org.json.JSONException
import org.json.JSONObject

/** Validates backup payloads before any live configuration or data is replaced. */
internal object ConfigBackupValidator {
    private val requiredBooleanKeys =
        listOf(
            "showThumbnails",
            "isWifiOnly",
            "useProxy",
            "safEnabled",
            "refreshLaEnabled",
            "vcpEnabled",
            "vcpDeclareLocal",
            "vcpGrantAll",
            "isWrapFilenames",
            "appUpdates",
            "useLogs",
        )

    private val requiredStringKeys = listOf("proxyProtocol", "proxyHost", "proxyUser")

    fun isDatabaseValid(json: String): Boolean =
        try {
            DatabaseBackup.decode(json)
            true
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: NoSuchElementException) {
            false
        }

    fun arePreferencesValid(json: String): Boolean =
        try {
            validatePreferences(json)
            true
        } catch (_: JSONException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    private fun validatePreferences(json: String) {
        val backup = JSONObject(json)
        requiredBooleanKeys.forEach { key -> backup.getBoolean(key) }
        requiredStringKeys.forEach { key -> backup.getString(key) }
        backup.getInt("proxyPort")
        SharedPreferencesBackup.themeValue(backup.get("isDarkTheme"))
    }
}
