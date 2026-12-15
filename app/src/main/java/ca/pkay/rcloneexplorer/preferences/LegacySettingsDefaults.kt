package ca.pkay.rcloneexplorer.preferences

import android.content.SharedPreferences

private val defaultLegacyBooleans =
    mapOf(
        SettingsKeys.SHOW_THUMBNAILS to DEFAULT_SHOW_THUMBNAILS,
        SettingsKeys.WIFI_ONLY_TRANSFERS to false,
        SettingsKeys.USE_PROXY to false,
        SettingsKeys.WRAP_FILENAMES to DEFAULT_WRAP_FILENAMES,
        SettingsKeys.APP_UPDATES to false,
        SettingsKeys.APP_NOTIFICATION_REPORTS to false,
        SettingsKeys.LOGS to false,
        SettingsKeys.ENABLE_SAF to false,
        SettingsKeys.REFRESH_LOCAL_ALIASES to DEFAULT_REFRESH_LOCAL_ALIASES,
        SettingsKeys.ENABLE_VCP to false,
        SettingsKeys.VCP_DECLARE_LOCAL to DEFAULT_VCP_DECLARE_LOCAL,
        SettingsKeys.VCP_GRANT_ALL to false,
    )

private val defaultLegacyLongs =
    mapOf(
        SettingsKeys.THUMBNAIL_SIZE_LIMIT to DEFAULT_THUMBNAIL_SIZE_LIMIT,
    )

private val defaultLegacyInts =
    mapOf(
        SettingsKeys.PROXY_PORT to DEFAULT_PROXY_PORT,
    )

private val defaultLegacyStrings =
    mapOf(
        SettingsKeys.PROXY_PROTOCOL to DEFAULT_PROXY_PROTOCOL,
        SettingsKeys.PROXY_HOST to DEFAULT_PROXY_HOST,
        SettingsKeys.PROXY_USERNAME to "",
        SettingsKeys.PROXY_PASSWORD to "",
    )

/**
 * Seeds missing defaults into the legacy SharedPreferences file on store creation.
 *
 * The legacy settings screens persisted XML defaults when opened. Seeding the same values keeps
 * un-migrated readers, backup export and the DataStore-backed Compose screens consistent even
 * before a key has been explicitly changed. Existing keys are never overwritten, and the theme
 * key is excluded so the legacy-to-new theme migration still sees only the old key.
 */
internal fun seedLegacyDefaults(legacy: SharedPreferences) {
    val editor = legacy.edit()
    var changed = false
    defaultLegacyBooleans.forEach { (name, value) ->
        if (!legacy.contains(name)) {
            editor.putBoolean(name, value)
            changed = true
        }
    }
    defaultLegacyLongs.forEach { (name, value) ->
        if (!legacy.contains(name)) {
            editor.putLong(name, value)
            changed = true
        }
    }
    defaultLegacyInts.forEach { (name, value) ->
        if (!legacy.contains(name)) {
            editor.putInt(name, value)
            changed = true
        }
    }
    defaultLegacyStrings.forEach { (name, value) ->
        if (!legacy.contains(name)) {
            editor.putString(name, value)
            changed = true
        }
    }
    if (changed) {
        editor.apply()
    }
}
