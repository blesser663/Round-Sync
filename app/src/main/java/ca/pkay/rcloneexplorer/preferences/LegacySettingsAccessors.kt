package ca.pkay.rcloneexplorer.preferences

internal fun SettingsStore.currentThemeMode(): String = legacy?.let { LegacySettingsValues.theme(it) } ?: DEFAULT_THEME

internal fun SettingsStore.logsEnabled(): Boolean =
    legacy?.let { LegacySettingsValues.bool(it, SettingsKeys.LOGS, DEFAULT_LOGS) } ?: DEFAULT_LOGS

internal fun SettingsStore.refreshLocalAliasesEnabled(): Boolean =
    legacy?.let {
        LegacySettingsValues.bool(
            it,
            SettingsKeys.REFRESH_LOCAL_ALIASES,
            DEFAULT_REFRESH_LOCAL_ALIASES,
        )
    } ?: DEFAULT_REFRESH_LOCAL_ALIASES

internal fun SettingsStore.proxyEnvironmentSettings(): LegacyProxySettings? =
    legacy
        ?.takeIf { LegacySettingsValues.bool(it, SettingsKeys.USE_PROXY, DEFAULT_USE_PROXY) }
        ?.let { preferences ->
            LegacyProxySettings(
                protocol =
                    LegacySettingsValues.string(
                        preferences,
                        SettingsKeys.PROXY_PROTOCOL,
                        DEFAULT_PROXY_PROTOCOL,
                    ),
                host =
                    LegacySettingsValues.string(
                        preferences,
                        SettingsKeys.PROXY_HOST,
                        DEFAULT_PROXY_HOST,
                    ),
                port =
                    LegacySettingsValues.int(
                        preferences,
                        SettingsKeys.PROXY_PORT,
                        DEFAULT_PROXY_PORT,
                    ),
                username =
                    LegacySettingsValues.string(
                        preferences,
                        SettingsKeys.PROXY_USERNAME,
                        DEFAULT_PROXY_USERNAME,
                    ),
                password =
                    LegacySettingsValues.string(
                        preferences,
                        SettingsKeys.PROXY_PASSWORD,
                        DEFAULT_PROXY_PASSWORD,
                    ),
                noProxyHosts =
                    LegacySettingsValues.string(
                        preferences,
                        SettingsKeys.NO_PROXY_HOSTS,
                        DEFAULT_NO_PROXY_HOSTS,
                    ),
            )
        }
