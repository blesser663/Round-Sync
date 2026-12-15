package ca.pkay.rcloneexplorer.preferences

import android.content.SharedPreferences
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator

private val defaultLegacyBooleans =
    mapOf(
        SettingsKeys.SHOW_THUMBNAILS to DEFAULT_SHOW_THUMBNAILS,
        SettingsKeys.WIFI_ONLY_TRANSFERS to DEFAULT_WIFI_ONLY_TRANSFERS,
        SettingsKeys.USE_PROXY to DEFAULT_USE_PROXY,
        SettingsKeys.WRAP_FILENAMES to DEFAULT_WRAP_FILENAMES,
        SettingsKeys.APP_UPDATES to DEFAULT_APP_UPDATES,
        SettingsKeys.APP_NOTIFICATION_REPORTS to DEFAULT_APP_NOTIFICATION_REPORTS,
        SettingsKeys.LOGS to DEFAULT_LOGS,
        SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS to DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
        SettingsKeys.ENABLE_SAF to DEFAULT_ENABLE_SAF,
        SettingsKeys.REFRESH_LOCAL_ALIASES to DEFAULT_REFRESH_LOCAL_ALIASES,
        SettingsKeys.ENABLE_VCP to DEFAULT_ENABLE_VCP,
        SettingsKeys.VCP_DECLARE_LOCAL to DEFAULT_VCP_DECLARE_LOCAL,
        SettingsKeys.VCP_GRANT_ALL to DEFAULT_VCP_GRANT_ALL,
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
        SettingsKeys.PROXY_USERNAME to DEFAULT_PROXY_USERNAME,
        SettingsKeys.PROXY_PASSWORD to DEFAULT_PROXY_PASSWORD,
        SettingsKeys.NO_PROXY_HOSTS to DEFAULT_NO_PROXY_HOSTS,
    )

/**
 * Seeds missing defaults into the legacy SharedPreferences file before readers run.
 *
 * Values match the active legacy runtime readers and backup defaults (which in some cases differed
 * from the removed preference XML defaults), so seeding does not change effective defaults for
 * existing installations. Existing keys are never overwritten, and the theme key is excluded so
 * the legacy-to-new theme migration still sees only the old key.
 */
internal fun seedLegacyDefaults(legacy: SharedPreferences) {
    ConfigFileCoordinator.withPreferencesLock {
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
}
