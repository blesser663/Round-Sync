package ca.pkay.rcloneexplorer.preferences

import android.content.SharedPreferences

/** Proxy settings read from the legacy compatibility mirror without copying its full map. */
internal data class LegacyProxySettings(
    val protocol: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val noProxyHosts: String,
)

private fun <T> SharedPreferences.tryRead(block: () -> T): T? =
    try {
        block()
    } catch (_: ClassCastException) {
        null
    }

private fun SharedPreferences.rawLegacyValue(name: String): Any? {
    if (!contains(name)) return null
    tryRead { getString(name, null) }?.let { return it }
    tryRead { getBoolean(name, false) }?.let { return it }
    tryRead { getInt(name, 0) }?.let { return it }
    tryRead { getLong(name, 0L) }?.let { return it }
    tryRead { getFloat(name, 0f) }?.let { return it }
    return null
}

private fun SharedPreferences.legacyBool(
    name: String,
    default: Boolean,
): Boolean =
    try {
        getBoolean(name, default)
    } catch (_: ClassCastException) {
        rawLegacyValue(name) as? Boolean ?: default
    }

private fun SharedPreferences.legacyString(
    name: String,
    default: String,
): String {
    if (!contains(name)) return default
    val direct =
        try {
            getString(name, default)
        } catch (_: ClassCastException) {
            null
        }
    if (direct != null) return direct
    return when (val raw = rawLegacyValue(name)) {
        is String -> raw
        is Number, is Boolean -> raw.toString()
        else -> default
    }
}

private fun SharedPreferences.legacyInt(
    name: String,
    default: Int,
): Int =
    try {
        getInt(name, default)
    } catch (_: ClassCastException) {
        when (val raw = rawLegacyValue(name)) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            else -> default
        }
    }

private fun SharedPreferences.legacyLong(
    name: String,
    default: Long,
): Long =
    try {
        getLong(name, default)
    } catch (_: ClassCastException) {
        when (val raw = rawLegacyValue(name)) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull() ?: default
            else -> default
        }
    }

private fun SharedPreferences.legacyTheme(): String {
    val migrated = rawLegacyValue(SettingsKeys.THEME)
    return when (migrated) {
        is String -> migrated
        is Number, is Boolean -> migrated.toString()
        else -> legacyOldTheme()
    }
}

private fun SharedPreferences.legacyOldTheme(): String {
    val oldTheme = rawLegacyValue(SettingsKeys.THEME_OLD)
    return if (oldTheme is Number || oldTheme is String) oldTheme.toString() else DEFAULT_THEME
}

internal fun legacySnapshot(legacy: SharedPreferences?): SettingsSnapshot {
    if (legacy == null) return SettingsSnapshot()
    return SettingsSnapshot(
        showThumbnails = legacy.legacyBool(SettingsKeys.SHOW_THUMBNAILS, DEFAULT_SHOW_THUMBNAILS),
        thumbnailSizeLimit =
            legacy.legacyLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, DEFAULT_THUMBNAIL_SIZE_LIMIT),
        wifiOnlyTransfers =
            legacy.legacyBool(SettingsKeys.WIFI_ONLY_TRANSFERS, DEFAULT_WIFI_ONLY_TRANSFERS),
        useProxy = legacy.legacyBool(SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY),
        proxyProtocol = legacy.legacyString(SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
        proxyHost = legacy.legacyString(SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
        proxyPort = legacy.legacyInt(SettingsKeys.PROXY_PORT, DEFAULT_PROXY_PORT),
        proxyUsername = legacy.legacyString(SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
        proxyPassword = legacy.legacyString(SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
        noProxyHosts = legacy.legacyString(SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
        theme = legacy.legacyTheme(),
        wrapFilenames = legacy.legacyBool(SettingsKeys.WRAP_FILENAMES, DEFAULT_WRAP_FILENAMES),
        appUpdates = legacy.legacyBool(SettingsKeys.APP_UPDATES, DEFAULT_APP_UPDATES),
        appNotificationReports =
            legacy.legacyBool(
                SettingsKeys.APP_NOTIFICATION_REPORTS,
                DEFAULT_APP_NOTIFICATION_REPORTS,
            ),
        logs = legacy.legacyBool(SettingsKeys.LOGS, DEFAULT_LOGS),
        serveAllowRemoteAccess =
            legacy.legacyBool(
                SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS,
                DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
            ),
        enableSaf = legacy.legacyBool(SettingsKeys.ENABLE_SAF, DEFAULT_ENABLE_SAF),
        refreshLocalAliases =
            legacy.legacyBool(
                SettingsKeys.REFRESH_LOCAL_ALIASES,
                DEFAULT_REFRESH_LOCAL_ALIASES,
            ),
        enableVcp = legacy.legacyBool(SettingsKeys.ENABLE_VCP, DEFAULT_ENABLE_VCP),
        vcpDeclareLocal =
            legacy.legacyBool(SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
        vcpGrantAll = legacy.legacyBool(SettingsKeys.VCP_GRANT_ALL, DEFAULT_VCP_GRANT_ALL),
    )
}

internal fun SettingsStore.currentThemeMode(): String = legacy?.legacyTheme() ?: DEFAULT_THEME

internal fun SettingsStore.logsEnabled(): Boolean = legacy?.legacyBool(SettingsKeys.LOGS, DEFAULT_LOGS) ?: DEFAULT_LOGS

internal fun SettingsStore.refreshLocalAliasesEnabled(): Boolean =
    legacy?.legacyBool(SettingsKeys.REFRESH_LOCAL_ALIASES, DEFAULT_REFRESH_LOCAL_ALIASES)
        ?: DEFAULT_REFRESH_LOCAL_ALIASES

internal fun SettingsStore.proxyEnvironmentSettings(): LegacyProxySettings? {
    val preferences = legacy ?: return null
    if (!preferences.legacyBool(SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY)) return null
    return LegacyProxySettings(
        protocol = preferences.legacyString(SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
        host = preferences.legacyString(SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
        port = preferences.legacyInt(SettingsKeys.PROXY_PORT, DEFAULT_PROXY_PORT),
        username = preferences.legacyString(SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
        password = preferences.legacyString(SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
        noProxyHosts =
            preferences.legacyString(SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
    )
}
