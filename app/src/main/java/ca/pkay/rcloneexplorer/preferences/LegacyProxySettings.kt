package ca.pkay.rcloneexplorer.preferences

/** Proxy settings read from the legacy compatibility mirror without copying its full map. */
internal data class LegacyProxySettings(
    val protocol: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val noProxyHosts: String,
)
