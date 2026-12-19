package ca.pkay.rcloneexplorer.ui

import android.util.Base64
import java.security.SecureRandom

internal data class ExplorerThumbnailParams(
    val auth: String,
    val port: Int,
) {
    companion object {
        const val DEFAULT_PORT = 29179

        fun create(
            allocatePort: (Int, Boolean) -> Int,
            randomBytes: (ByteArray) -> Unit = { bytes -> SecureRandom().nextBytes(bytes) },
        ): ExplorerThumbnailParams {
            val values = ByteArray(16)
            randomBytes(values)
            val auth =
                Base64.encodeToString(
                    values,
                    Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE,
                )
            return ExplorerThumbnailParams(
                auth = auth,
                port = allocatePort(DEFAULT_PORT, true),
            )
        }
    }
}
