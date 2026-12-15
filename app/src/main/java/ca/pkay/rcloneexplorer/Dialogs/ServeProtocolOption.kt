package ca.pkay.rcloneexplorer.Dialogs

import android.text.InputType
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone

internal data class ServeProtocolOption(
    val labelRes: Int,
    val protocol: Int,
)

internal val serveProtocolOptions =
    listOf(
        ServeProtocolOption(R.string.provider_ftp, Rclone.SERVE_PROTOCOL_FTP),
        ServeProtocolOption(R.string.serve_dlna, Rclone.SERVE_PROTOCOL_DLNA),
        ServeProtocolOption(R.string.provider_http, Rclone.SERVE_PROTOCOL_HTTP),
        ServeProtocolOption(R.string.provider_webdav, Rclone.SERVE_PROTOCOL_WEBDAV),
    )

internal fun isPasswordInputType(inputType: Int): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
        variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
        variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
}
