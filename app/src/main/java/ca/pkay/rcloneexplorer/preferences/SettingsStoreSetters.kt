package ca.pkay.rcloneexplorer.preferences

suspend fun SettingsStore.setShowThumbnails(value: Boolean) = writeBoolean(SettingsKeys.SHOW_THUMBNAILS, value)

suspend fun SettingsStore.setThumbnailSizeLimit(bytes: Long) = writeLong(SettingsKeys.THUMBNAIL_SIZE_LIMIT, bytes)

suspend fun SettingsStore.setWifiOnlyTransfers(value: Boolean) = writeBoolean(SettingsKeys.WIFI_ONLY_TRANSFERS, value)

suspend fun SettingsStore.setTheme(value: String) = writeString(SettingsKeys.THEME, value)
