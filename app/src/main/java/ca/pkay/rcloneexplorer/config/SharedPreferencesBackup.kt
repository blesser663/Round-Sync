package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.DEFAULT_APP_NOTIFICATION_REPORTS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_NO_PROXY_HOSTS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_HOST
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PASSWORD
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PORT
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PROTOCOL
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_USERNAME
import ca.pkay.rcloneexplorer.preferences.DEFAULT_REFRESH_LOCAL_ALIASES
import ca.pkay.rcloneexplorer.preferences.DEFAULT_SERVE_ALLOW_REMOTE_ACCESS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_SHOW_THUMBNAILS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_THUMBNAIL_SIZE_LIMIT
import ca.pkay.rcloneexplorer.preferences.DEFAULT_VCP_DECLARE_LOCAL
import ca.pkay.rcloneexplorer.preferences.SettingsKeys
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.util.ActivityHelper
import org.json.JSONException
import org.json.JSONObject

private data class BooleanSetting(
    val jsonKey: String,
    val prefKey: String,
    val default: Boolean,
)

private data class StringSetting(
    val jsonKey: String,
    val prefKey: String,
    val default: String,
)

private data class IntSetting(
    val jsonKey: String,
    val prefKey: String,
    val default: Int,
)

private data class LongSetting(
    val jsonKey: String,
    val prefKey: String,
    val default: Long,
)

private val booleanSettings =
    listOf(
        BooleanSetting("showThumbnails", SettingsKeys.SHOW_THUMBNAILS, DEFAULT_SHOW_THUMBNAILS),
        BooleanSetting("isWifiOnly", SettingsKeys.WIFI_ONLY_TRANSFERS, false),
        BooleanSetting("useProxy", SettingsKeys.USE_PROXY, false),
        BooleanSetting("safEnabled", SettingsKeys.ENABLE_SAF, false),
        BooleanSetting(
            "refreshLaEnabled",
            SettingsKeys.REFRESH_LOCAL_ALIASES,
            DEFAULT_REFRESH_LOCAL_ALIASES,
        ),
        BooleanSetting("vcpEnabled", SettingsKeys.ENABLE_VCP, false),
        BooleanSetting("vcpDeclareLocal", SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
        BooleanSetting("vcpGrantAll", SettingsKeys.VCP_GRANT_ALL, false),
        BooleanSetting("isWrapFilenames", SettingsKeys.WRAP_FILENAMES, true),
        BooleanSetting("appUpdates", SettingsKeys.APP_UPDATES, false),
        BooleanSetting(
            "appNotificationReports",
            SettingsKeys.APP_NOTIFICATION_REPORTS,
            DEFAULT_APP_NOTIFICATION_REPORTS,
        ),
        BooleanSetting(
            "serveAllowRemoteAccess",
            SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS,
            DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
        ),
        BooleanSetting("useLogs", SettingsKeys.LOGS, false),
    )

private val stringSettings =
    listOf(
        StringSetting("proxyProtocol", SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
        StringSetting("proxyHost", SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
        StringSetting("proxyUser", SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
        StringSetting("proxyPassword", SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
        StringSetting("noProxyHosts", SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
    )

private val intSettings =
    listOf(
        IntSetting("proxyPort", SettingsKeys.PROXY_PORT, DEFAULT_PROXY_PORT),
    )

private val longSettings =
    listOf(
        LongSetting(
            "thumbnailSizeLimit",
            SettingsKeys.THUMBNAIL_SIZE_LIMIT,
            DEFAULT_THUMBNAIL_SIZE_LIMIT,
        ),
    )

object SharedPreferencesBackup {
    @JvmStatic
    @Throws(JSONException::class)
    fun export(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val oldTheme =
            prefs.getInt(context.getString(R.string.pref_key_theme_old), ActivityHelper.FOLLOW_SYSTEM)
        val json = JSONObject()
        booleanSettings.forEach { setting ->
            json.put(
                setting.jsonKey,
                prefs.getBoolean(setting.prefKey, setting.default),
            )
        }
        stringSettings.forEach { setting ->
            json.put(
                setting.jsonKey,
                prefs.getString(setting.prefKey, setting.default),
            )
        }
        intSettings.forEach { setting ->
            json.put(setting.jsonKey, prefs.getInt(setting.prefKey, setting.default))
        }
        longSettings.forEach { setting ->
            json.put(setting.jsonKey, prefs.getLong(setting.prefKey, setting.default))
        }
        json.put(
            "allowWhileIdle",
            prefs.getBoolean(
                context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                false,
            ),
        )
        json.put(
            "isDarkTheme",
            prefs.getString(SettingsKeys.THEME, oldTheme.toString()),
        )
        return json.toString()
    }

    @Throws(JSONException::class)
    suspend fun importJson(
        json: String,
        context: Context,
    ) {
        val backup = JSONObject(json)
        validateBackupFields(backup)
        val importedKeys = linkedSetOf<String>()
        val allowWhileIdleKey =
            context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle)
        val editorUpdate: SharedPreferences.Editor.() -> Unit = {
            booleanSettings.forEach { setting ->
                if (backup.has(setting.jsonKey)) {
                    putBoolean(setting.prefKey, backup.getBoolean(setting.jsonKey))
                    importedKeys += setting.prefKey
                }
            }
            stringSettings.forEach { setting ->
                if (backup.has(setting.jsonKey)) {
                    putString(setting.prefKey, backup.getString(setting.jsonKey))
                    importedKeys += setting.prefKey
                }
            }
            intSettings.forEach { setting ->
                if (backup.has(setting.jsonKey)) {
                    putInt(setting.prefKey, backup.getInt(setting.jsonKey))
                    importedKeys += setting.prefKey
                }
            }
            longSettings.forEach { setting ->
                if (backup.has(setting.jsonKey)) {
                    putLong(setting.prefKey, backup.getLong(setting.jsonKey))
                    importedKeys += setting.prefKey
                }
            }
            if (backup.has("allowWhileIdle")) {
                putBoolean(allowWhileIdleKey, backup.getBoolean("allowWhileIdle"))
                importedKeys += allowWhileIdleKey
            }
            if (backup.has("isDarkTheme")) {
                putString(SettingsKeys.THEME, themeValue(backup.get("isDarkTheme")))
                importedKeys += SettingsKeys.THEME
            }
        }
        // Apply through the settings seam so the compatibility mirror and DataStore stay ordered
        // and fields absent from older backups are left untouched.
        SettingsStore(context).applyLegacyImport(importedKeys, editorUpdate)
    }

    internal fun validateBackupFields(backup: JSONObject) {
        booleanSettings.forEach { setting ->
            if (backup.has(setting.jsonKey)) {
                backup.getBoolean(setting.jsonKey)
            }
        }
        stringSettings.forEach { setting ->
            if (backup.has(setting.jsonKey) && backup.get(setting.jsonKey) !is String) {
                throw JSONException("Invalid string field: ${setting.jsonKey}")
            }
        }
        intSettings.forEach { setting ->
            if (backup.has(setting.jsonKey)) {
                backup.getInt(setting.jsonKey)
            }
        }
        longSettings.forEach { setting ->
            if (backup.has(setting.jsonKey)) {
                backup.getLong(setting.jsonKey)
            }
        }
        if (backup.has("allowWhileIdle")) {
            backup.getBoolean("allowWhileIdle")
        }
        if (backup.has("isDarkTheme")) {
            themeValue(backup.get("isDarkTheme"))
        }
    }

    internal fun themeValue(raw: Any): String =
        when (raw) {
            is Boolean -> if (raw) ActivityHelper.DARK else ActivityHelper.LIGHT
            is String -> raw.toInt()
            else -> throw IllegalArgumentException("Invalid backup theme")
        }.toString()
}
