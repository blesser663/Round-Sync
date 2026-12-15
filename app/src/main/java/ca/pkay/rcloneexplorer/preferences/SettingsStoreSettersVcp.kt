package ca.pkay.rcloneexplorer.preferences

suspend fun SettingsStore.setWrapFilenames(value: Boolean) = writeBoolean(SettingsKeys.WRAP_FILENAMES, value)

suspend fun SettingsStore.setAppUpdates(value: Boolean) = writeBoolean(SettingsKeys.APP_UPDATES, value)

suspend fun SettingsStore.setAppNotificationReports(value: Boolean) =
    writeBoolean(SettingsKeys.APP_NOTIFICATION_REPORTS, value)

suspend fun SettingsStore.setLogs(value: Boolean) = writeBoolean(SettingsKeys.LOGS, value)

suspend fun SettingsStore.setServeAllowRemoteAccess(value: Boolean) =
    writeBoolean(SettingsKeys.SERVE_ALLOW_REMOTE_ACCESS, value)

suspend fun SettingsStore.setEnableSaf(value: Boolean) = writeBoolean(SettingsKeys.ENABLE_SAF, value)

suspend fun SettingsStore.setRefreshLocalAliases(value: Boolean) =
    writeBoolean(SettingsKeys.REFRESH_LOCAL_ALIASES, value)

suspend fun SettingsStore.setEnableVcp(value: Boolean) = writeBoolean(SettingsKeys.ENABLE_VCP, value)

suspend fun SettingsStore.setVcpDeclareLocal(value: Boolean) = writeBoolean(SettingsKeys.VCP_DECLARE_LOCAL, value)

suspend fun SettingsStore.setVcpGrantAll(value: Boolean) = writeBoolean(SettingsKeys.VCP_GRANT_ALL, value)
