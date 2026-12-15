package ca.pkay.rcloneexplorer.preferences

suspend fun SettingsStore.setUseProxy(value: Boolean) = writeBoolean(SettingsKeys.USE_PROXY, value)

suspend fun SettingsStore.setProxyProtocol(value: String) = writeString(SettingsKeys.PROXY_PROTOCOL, value)

suspend fun SettingsStore.setProxyHost(value: String) = writeString(SettingsKeys.PROXY_HOST, value)

suspend fun SettingsStore.setProxyPort(value: Int) = writeInt(SettingsKeys.PROXY_PORT, value)

suspend fun SettingsStore.setProxyUsername(value: String) = writeString(SettingsKeys.PROXY_USERNAME, value)

suspend fun SettingsStore.setProxyPassword(value: String) = writeString(SettingsKeys.PROXY_PASSWORD, value)

suspend fun SettingsStore.setNoProxyHosts(value: String) = writeString(SettingsKeys.NO_PROXY_HOSTS, value)
