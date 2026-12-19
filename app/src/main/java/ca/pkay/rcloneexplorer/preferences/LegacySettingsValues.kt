package ca.pkay.rcloneexplorer.preferences

import android.content.SharedPreferences

/** Typed reads over the legacy compatibility mirror that avoid copying the full preference map. */
internal object LegacySettingsValues {
    fun snapshot(legacy: SharedPreferences?): SettingsSnapshot =
        if (legacy == null) {
            SettingsSnapshot()
        } else {
            SettingsSnapshot(
                showThumbnails = bool(legacy, SettingsKeys.SHOW_THUMBNAILS, DEFAULT_SHOW_THUMBNAILS),
                thumbnailSizeLimit =
                    long(legacy, SettingsKeys.THUMBNAIL_SIZE_LIMIT, DEFAULT_THUMBNAIL_SIZE_LIMIT),
                wifiOnlyTransfers =
                    bool(legacy, SettingsKeys.WIFI_ONLY_TRANSFERS, DEFAULT_WIFI_ONLY_TRANSFERS),
                useProxy = bool(legacy, SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY),
                proxyProtocol = string(legacy, SettingsKeys.PROXY_PROTOCOL, DEFAULT_PROXY_PROTOCOL),
                proxyHost = string(legacy, SettingsKeys.PROXY_HOST, DEFAULT_PROXY_HOST),
                proxyPort = int(legacy, SettingsKeys.PROXY_PORT, DEFAULT_PROXY_PORT),
                proxyUsername = string(legacy, SettingsKeys.PROXY_USERNAME, DEFAULT_PROXY_USERNAME),
                proxyPassword = string(legacy, SettingsKeys.PROXY_PASSWORD, DEFAULT_PROXY_PASSWORD),
                noProxyHosts = string(legacy, SettingsKeys.NO_PROXY_HOSTS, DEFAULT_NO_PROXY_HOSTS),
                theme = theme(legacy),
                wrapFilenames = bool(legacy, SettingsKeys.WRAP_FILENAMES, DEFAULT_WRAP_FILENAMES),
                appUpdates = bool(legacy, SettingsKeys.APP_UPDATES, DEFAULT_APP_UPDATES),
                appNotificationReports =
                    bool(
                        legacy,
                        SettingsKeys.APP_NOTIFICATION_REPORTS,
                        DEFAULT_APP_NOTIFICATION_REPORTS,
                    ),
                logs = bool(legacy, SettingsKeys.LOGS, DEFAULT_LOGS),
                serveAllowRemoteAccess =
                    bool(
                        legacy,
                        SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS,
                        DEFAULT_SERVE_ALLOW_REMOTE_ACCESS,
                    ),
                enableSaf = bool(legacy, SettingsKeys.ENABLE_SAF, DEFAULT_ENABLE_SAF),
                refreshLocalAliases =
                    bool(
                        legacy,
                        SettingsKeys.REFRESH_LOCAL_ALIASES,
                        DEFAULT_REFRESH_LOCAL_ALIASES,
                    ),
                enableVcp = bool(legacy, SettingsKeys.ENABLE_VCP, DEFAULT_ENABLE_VCP),
                vcpDeclareLocal =
                    bool(legacy, SettingsKeys.VCP_DECLARE_LOCAL, DEFAULT_VCP_DECLARE_LOCAL),
                vcpGrantAll = bool(legacy, SettingsKeys.VCP_GRANT_ALL, DEFAULT_VCP_GRANT_ALL),
            )
        }

    fun theme(legacy: SharedPreferences): String {
        val migrated = legacy.rawLegacyValue(SettingsKeys.THEME)
        return when (migrated) {
            is String -> migrated
            is Number, is Boolean -> migrated.toString()
            else -> legacy.oldTheme()
        }
    }

    fun bool(
        legacy: SharedPreferences,
        name: String,
        default: Boolean,
    ): Boolean =
        try {
            legacy.getBoolean(name, default)
        } catch (_: ClassCastException) {
            legacy.rawLegacyValue(name) as? Boolean ?: default
        }

    fun string(
        legacy: SharedPreferences,
        name: String,
        default: String,
    ): String {
        val direct =
            try {
                legacy.getString(name, default)
            } catch (_: ClassCastException) {
                null
            }
        return direct
            ?: when (val raw = legacy.rawLegacyValue(name)) {
                is String -> raw
                is Number, is Boolean -> raw.toString()
                else -> default
            }
    }

    fun int(
        legacy: SharedPreferences,
        name: String,
        default: Int,
    ): Int =
        try {
            legacy.getInt(name, default)
        } catch (_: ClassCastException) {
            when (val raw = legacy.rawLegacyValue(name)) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull() ?: default
                else -> default
            }
        }

    fun long(
        legacy: SharedPreferences,
        name: String,
        default: Long,
    ): Long =
        try {
            legacy.getLong(name, default)
        } catch (_: ClassCastException) {
            when (val raw = legacy.rawLegacyValue(name)) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull() ?: default
                else -> default
            }
        }

    private fun SharedPreferences.oldTheme(): String {
        val oldTheme = rawLegacyValue(SettingsKeys.THEME_OLD)
        return if (oldTheme is Number || oldTheme is String) oldTheme.toString() else DEFAULT_THEME
    }

    private fun SharedPreferences.rawLegacyValue(name: String): Any? {
        if (!contains(name)) return null
        var result: Any? = null
        var index = 0
        while (result == null && index < RAW_READERS) {
            result =
                when (index) {
                    0 -> tryRead { getString(name, null) }
                    1 -> tryRead { getBoolean(name, false) }
                    2 -> tryRead { getInt(name, 0) }
                    3 -> tryRead { getLong(name, 0L) }
                    else -> tryRead { getFloat(name, 0f) }
                }
            index++
        }
        return result
    }

    private fun <T> SharedPreferences.tryRead(block: () -> T): T? =
        try {
            block()
        } catch (_: ClassCastException) {
            null
        }

    private const val RAW_READERS = 5
}
