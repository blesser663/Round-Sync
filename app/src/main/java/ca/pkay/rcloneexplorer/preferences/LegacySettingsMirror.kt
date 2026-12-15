package ca.pkay.rcloneexplorer.preferences

private fun legacyBoolean(
    values: Map<String, *>,
    name: String,
    default: Boolean,
): Boolean = values[name] as? Boolean ?: default

private fun legacyString(
    values: Map<String, *>,
    name: String,
    default: String,
): String =
    when (val raw = values[name]) {
        is String -> raw
        is Number, is Boolean -> raw.toString()
        else -> default
    }

private fun legacyLong(
    values: Map<String, *>,
    name: String,
    default: Long,
): Long =
    when (val raw = values[name]) {
        is Number -> raw.toLong()
        is String -> raw.toLongOrNull() ?: default
        else -> default
    }

private fun legacyInt(
    values: Map<String, *>,
    name: String,
    default: Int,
): Int =
    when (val raw = values[name]) {
        is Number -> raw.toInt()
        is String -> raw.toIntOrNull() ?: default
        else -> default
    }

private fun legacyTheme(values: Map<String, *>): String {
    val migratedTheme = values[SettingsKeys.THEME]
    val oldTheme = values[SettingsKeys.THEME_OLD]
    return when {
        migratedTheme is String -> migratedTheme
        migratedTheme is Number || migratedTheme is Boolean -> migratedTheme.toString()
        oldTheme is Number || oldTheme is String -> oldTheme.toString()
        else -> DEFAULT_THEME
    }
}

internal fun toLegacySnapshot(values: Map<String, *>): SettingsSnapshot =
    SettingsSnapshot(
        showThumbnails = legacyBoolean(values, SettingsKeys.SHOW_THUMBNAILS, DEFAULT_SHOW_THUMBNAILS),
        thumbnailSizeLimit =
            legacyLong(values, SettingsKeys.THUMBNAIL_SIZE_LIMIT, DEFAULT_THUMBNAIL_SIZE_LIMIT),
        wifiOnlyTransfers =
            legacyBoolean(values, SettingsKeys.WIFI_ONLY_TRANSFERS, DEFAULT_WIFI_ONLY_TRANSFERS),
        useProxy = legacyBoolean(values, SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY),
        proxyProtocol = legacyString(values, SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
        proxyHost = legacyString(values, SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
        proxyPort = legacyInt(values, SettingsKeys.PROXY_PORT, DEFAULT_PROXY_PORT),
        proxyUsername = legacyString(values, SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
        proxyPassword = legacyString(values, SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
        noProxyHosts = legacyString(values, SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
        theme = legacyTheme(values),
        wrapFilenames = legacyBoolean(values, SettingsKeys.WRAP_FILENAMES, DEFAULT_WRAP_FILENAMES),
        appUpdates = legacyBoolean(values, SettingsKeys.APP_UPDATES, DEFAULT_APP_UPDATES),
        appNotificationReports =
            legacyBoolean(
                values,
                SettingsKeys.APP_NOTIFICATION_REPORTS,
                DEFAULT_APP_NOTIFICATION_REPORTS,
            ),
        logs = legacyBoolean(values, SettingsKeys.LOGS, DEFAULT_LOGS),
        serveAllowRemoteAccess =
            legacyBoolean(
                values,
                SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS,
                DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
            ),
        enableSaf = legacyBoolean(values, SettingsKeys.ENABLE_SAF, DEFAULT_ENABLE_SAF),
        refreshLocalAliases =
            legacyBoolean(
                values,
                SettingsKeys.REFRESH_LOCAL_ALIASES,
                DEFAULT_REFRESH_LOCAL_ALIASES,
            ),
        enableVcp = legacyBoolean(values, SettingsKeys.ENABLE_VCP, DEFAULT_ENABLE_VCP),
        vcpDeclareLocal =
            legacyBoolean(values, SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
        vcpGrantAll = legacyBoolean(values, SettingsKeys.VCP_GRANT_ALL, DEFAULT_VCP_GRANT_ALL),
    )

/**
 * Removes a compatibility-mirror entry that is still owned by an un-migrated component.
 * DataStore does not own [key], so only the legacy entry is cleared under the shared lock.
 */
internal suspend fun SettingsStore.clearLegacyMirrorKey(key: String) {
    applyLegacyImport(emptySet(), block = { remove(key) }, markMigrated = false)
}
