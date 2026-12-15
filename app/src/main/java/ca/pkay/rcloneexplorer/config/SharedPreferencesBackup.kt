package ca.pkay.rcloneexplorer.config

import android.content.Context
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.util.ActivityHelper
import kotlinx.coroutines.runBlocking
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
                put("showThumbnails", prefs.getBoolean(context.getString(R.string.pref_key_show_thumbnails), false))
                put("isWifiOnly", prefs.getBoolean(context.getString(R.string.pref_key_wifi_only_transfers), false))
                put(
                    "allowWhileIdle",
                    prefs.getBoolean(
                        context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                        false,
                    ),
                )
                put("useProxy", prefs.getBoolean(context.getString(R.string.pref_key_use_proxy), false))
                put("proxyProtocol", prefs.getString(context.getString(R.string.pref_key_proxy_protocol), "http"))
                put("proxyHost", prefs.getString(context.getString(R.string.pref_key_proxy_host), "localhost"))
                put("proxyPort", prefs.getInt(context.getString(R.string.pref_key_proxy_port), 8080))
                put("proxyUser", prefs.getString(context.getString(R.string.pref_key_proxy_username), ""))
                put("safEnabled", prefs.getBoolean(context.getString(R.string.pref_key_enable_saf), false))
                put(
                    "refreshLaEnabled",
                    prefs.getBoolean(context.getString(R.string.pref_key_refresh_local_aliases), true),
                )
                put("vcpEnabled", prefs.getBoolean(context.getString(R.string.pref_key_enable_vcp), false))
                put("vcpDeclareLocal", prefs.getBoolean(context.getString(R.string.pref_key_vcp_declare_local), true))
                put("vcpGrantAll", prefs.getBoolean(context.getString(R.string.pref_key_vcp_grant_all), false))
                put("isDarkTheme", prefs.getString(context.getString(R.string.pref_key_theme), oldTheme.toString()))
                put("isWrapFilenames", prefs.getBoolean(context.getString(R.string.pref_key_wrap_filenames), true))
                put("appUpdates", prefs.getBoolean(context.getString(R.string.pref_key_app_updates), false))
                put("useLogs", prefs.getBoolean(context.getString(R.string.pref_key_logs), false))
            }.toString()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(
        json: String,
        context: Context,
    ) {
        val backup = JSONObject(json)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        with(prefs.edit()) {
            putBoolean(context.getString(R.string.pref_key_show_thumbnails), backup.getBoolean("showThumbnails"))
            putBoolean(context.getString(R.string.pref_key_wifi_only_transfers), backup.getBoolean("isWifiOnly"))
            putBoolean(
                context.getString(R.string.shared_preferences_allow_sync_trigger_while_idle),
                backup.optBoolean("allowWhileIdle", false),
            )
            putBoolean(context.getString(R.string.pref_key_use_proxy), backup.getBoolean("useProxy"))
            putString(context.getString(R.string.pref_key_proxy_protocol), backup.getString("proxyProtocol"))
            putString(context.getString(R.string.pref_key_proxy_host), backup.getString("proxyHost"))
            putInt(context.getString(R.string.pref_key_proxy_port), backup.getInt("proxyPort"))
            putString(context.getString(R.string.pref_key_proxy_username), backup.getString("proxyUser"))
            putBoolean(context.getString(R.string.pref_key_enable_saf), backup.getBoolean("safEnabled"))
            putBoolean(
                context.getString(R.string.pref_key_refresh_local_aliases),
                backup.getBoolean("refreshLaEnabled"),
            )
            putBoolean(context.getString(R.string.pref_key_enable_vcp), backup.getBoolean("vcpEnabled"))
            putBoolean(context.getString(R.string.pref_key_vcp_declare_local), backup.getBoolean("vcpDeclareLocal"))
            putBoolean(context.getString(R.string.pref_key_vcp_grant_all), backup.getBoolean("vcpGrantAll"))
            putString(context.getString(R.string.pref_key_theme), themeValue(backup.get("isDarkTheme")))
            putBoolean(context.getString(R.string.pref_key_wrap_filenames), backup.getBoolean("isWrapFilenames"))
            putBoolean(context.getString(R.string.pref_key_app_updates), backup.getBoolean("appUpdates"))
            putBoolean(context.getString(R.string.pref_key_logs), backup.getBoolean("useLogs"))
            apply()
        }
        // Backup import writes the legacy file; keep the DataStore seam in sync as well.
        runBlocking { SettingsStore(context).refreshFromLegacyPreferences() }
    }

    internal fun themeValue(raw: Any): String =
        when (raw) {
            is Boolean -> if (raw) ActivityHelper.DARK else ActivityHelper.LIGHT
            is String -> raw.toInt()
            else -> throw IllegalArgumentException("Invalid backup theme")
        }.toString()
}
