package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.DEFAULT_APP_NOTIFICATION_REPORTS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_HOST
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PASSWORD
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PORT
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_PROTOCOL
import ca.pkay.rcloneexplorer.preferences.DEFAULT_PROXY_USERNAME
import ca.pkay.rcloneexplorer.preferences.DEFAULT_REFRESH_LOCAL_ALIASES
import ca.pkay.rcloneexplorer.preferences.DEFAULT_SHOW_THUMBNAILS
import ca.pkay.rcloneexplorer.preferences.DEFAULT_THUMBNAIL_SIZE_LIMIT
import ca.pkay.rcloneexplorer.preferences.DEFAULT_VCP_DECLARE_LOCAL
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.util.ActivityHelper
import org.json.JSONException
import org.json.JSONObject

object SharedPreferencesBackup {
    @JvmStatic
    @Throws(JSONException::class)
    fun export(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val oldTheme = prefs.getInt(context.getString(R.string.pref_key_theme_old), ActivityHelper.FOLLOW_SYSTEM)
        return JSONObject()
            .apply {
                put(
                    "showThumbnails",
                    prefs.getBoolean(
                        context.getString(R.string.pref_key_show_thumbnails),
                        DEFAULT_SHOW_THUMBNAILS,
                    ),
                )
                put(
                    "thumbnailSizeLimit",
                    prefs.getLong(
                        context.getString(R.string.pref_key_thumbnail_size_limit),
                        DEFAULT_THUMBNAIL_SIZE_LIMIT,
                    ),
                )
                put("isWifiOnly", prefs.getBoolean(context.getString(R.string.pref_key_wifi_only_transfers), false))
                put(
                    "allowWhileIdle",
                    prefs.getBoolean(
                        context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                        false,
                    ),
                )
                put("useProxy", prefs.getBoolean(context.getString(R.string.pref_key_use_proxy), false))
                put(
                    "proxyProtocol",
                    prefs.getString(
                        context.getString(R.string.pref_key_proxy_protocol),
                        DEFAULT_PROXY_PROTOCOL,
                    ),
                )
                put(
                    "proxyHost",
                    prefs.getString(
                        context.getString(R.string.pref_key_proxy_host),
                        DEFAULT_PROXY_HOST,
                    ),
                )
                put(
                    "proxyPort",
                    prefs.getInt(
                        context.getString(R.string.pref_key_proxy_port),
                        DEFAULT_PROXY_PORT,
                    ),
                )
                put(
                    "proxyUser",
                    prefs.getString(
                        context.getString(R.string.pref_key_proxy_username),
                        DEFAULT_PROXY_USERNAME,
                    ),
                )
                put(
                    "proxyPassword",
                    prefs.getString(
                        context.getString(R.string.pref_key_proxy_password),
                        DEFAULT_PROXY_PASSWORD,
                    ),
                )
                put(
                    "safEnabled",
                    prefs.getBoolean(context.getString(R.string.pref_key_enable_saf), false),
                )
                put(
                    "refreshLaEnabled",
                    prefs.getBoolean(
                        context.getString(R.string.pref_key_refresh_local_aliases),
                        DEFAULT_REFRESH_LOCAL_ALIASES,
                    ),
                )
                put(
                    "vcpEnabled",
                    prefs.getBoolean(context.getString(R.string.pref_key_enable_vcp), false),
                )
                put(
                    "vcpDeclareLocal",
                    prefs.getBoolean(
                        context.getString(R.string.pref_key_vcp_declare_local),
                        DEFAULT_VCP_DECLARE_LOCAL,
                    ),
                )
                put(
                    "vcpGrantAll",
                    prefs.getBoolean(context.getString(R.string.pref_key_vcp_grant_all), false),
                )
                put(
                    "isDarkTheme",
                    prefs.getString(context.getString(R.string.pref_key_theme), oldTheme.toString()),
                )
                put(
                    "isWrapFilenames",
                    prefs.getBoolean(context.getString(R.string.pref_key_wrap_filenames), true),
                )
                put(
                    "appUpdates",
                    prefs.getBoolean(context.getString(R.string.pref_key_app_updates), false),
                )
                put(
                    "appNotificationReports",
                    prefs.getBoolean(
                        context.getString(R.string.pref_key_app_notification_reports),
                        DEFAULT_APP_NOTIFICATION_REPORTS,
                    ),
                )
                put("useLogs", prefs.getBoolean(context.getString(R.string.pref_key_logs), false))
            }.toString()
    }

    @Throws(JSONException::class)
    suspend fun importJson(
        json: String,
        context: Context,
    ) {
        val backup = JSONObject(json)
        val importedKeys = linkedSetOf<String>()
        val editorUpdate: SharedPreferences.Editor.() -> Unit = {
            fun <T> importPresent(
                jsonKey: String,
                prefKeyRes: Int,
                read: (String) -> T,
                write: (String, T) -> Unit,
            ) {
                if (!backup.has(jsonKey)) {
                    return
                }
                val prefKey = context.getString(prefKeyRes)
                write(prefKey, read(jsonKey))
                importedKeys += prefKey
            }
            importPresent("showThumbnails", R.string.pref_key_show_thumbnails, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            importPresent("isWifiOnly", R.string.pref_key_wifi_only_transfers, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            if (backup.has("allowWhileIdle")) {
                val prefKey = context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle)
                putBoolean(prefKey, backup.getBoolean("allowWhileIdle"))
                importedKeys += prefKey
            }
            importPresent("useProxy", R.string.pref_key_use_proxy, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            importPresent("proxyProtocol", R.string.pref_key_proxy_protocol, {
                backup.getString(it)
            }, { key, value -> putString(key, value) })
            importPresent("proxyHost", R.string.pref_key_proxy_host, {
                backup.getString(it)
            }, { key, value -> putString(key, value) })
            importPresent(
                "proxyPort",
                R.string.pref_key_proxy_port,
                { backup.getInt(it) },
                { key, value -> putInt(key, value) },
            )
            importPresent("proxyUser", R.string.pref_key_proxy_username, {
                backup.getString(it)
            }, { key, value -> putString(key, value) })
            importPresent("proxyPassword", R.string.pref_key_proxy_password, {
                backup.getString(it)
            }, { key, value -> putString(key, value) })
            importPresent("safEnabled", R.string.pref_key_enable_saf, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            importPresent(
                "refreshLaEnabled",
                R.string.pref_key_refresh_local_aliases,
                { backup.getBoolean(it) },
                { key, value -> putBoolean(key, value) },
            )
            importPresent("vcpEnabled", R.string.pref_key_enable_vcp, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            importPresent(
                "vcpDeclareLocal",
                R.string.pref_key_vcp_declare_local,
                { backup.getBoolean(it) },
                { key, value -> putBoolean(key, value) },
            )
            importPresent("vcpGrantAll", R.string.pref_key_vcp_grant_all, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            if (backup.has("isDarkTheme")) {
                val prefKey = context.getString(R.string.pref_key_theme)
                putString(prefKey, themeValue(backup.get("isDarkTheme")))
                importedKeys += prefKey
            }
            importPresent("isWrapFilenames", R.string.pref_key_wrap_filenames, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            importPresent("appUpdates", R.string.pref_key_app_updates, {
                backup.getBoolean(it)
            }, { key, value -> putBoolean(key, value) })
            if (backup.has("thumbnailSizeLimit")) {
                val prefKey = context.getString(R.string.pref_key_thumbnail_size_limit)
                putLong(prefKey, backup.getLong("thumbnailSizeLimit"))
                importedKeys += prefKey
            }
            if (backup.has("appNotificationReports")) {
                val prefKey = context.getString(R.string.pref_key_app_notification_reports)
                putBoolean(prefKey, backup.getBoolean("appNotificationReports"))
                importedKeys += prefKey
            }
            importPresent(
                "useLogs",
                R.string.pref_key_logs,
                { backup.getBoolean(it) },
                { key, value -> putBoolean(key, value) },
            )
        }
        // Apply through the settings seam so the compatibility mirror and DataStore stay ordered
        // and fields absent from older backups are left untouched.
        SettingsStore(context).applyLegacyImport(importedKeys, editorUpdate)
    }

    internal fun themeValue(raw: Any): String =
        when (raw) {
            is Boolean -> if (raw) ActivityHelper.DARK else ActivityHelper.LIGHT
            is String -> raw.toInt()
            else -> throw IllegalArgumentException("Invalid backup theme")
        }.toString()
}
