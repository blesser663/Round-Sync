package ca.pkay.rcloneexplorer.Dialogs

import android.text.InputType
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogModelsTest {
    @Test
    fun serveProtocolOptionsKeepOrderAndProtocolIds() {
        assertEquals(
            listOf(
                R.string.provider_ftp,
                R.string.serve_dlna,
                R.string.provider_http,
                R.string.provider_webdav,
            ),
            serveProtocolOptions.map { it.labelRes },
        )
        assertEquals(
            listOf(
                Rclone.SERVE_PROTOCOL_FTP,
                Rclone.SERVE_PROTOCOL_DLNA,
                Rclone.SERVE_PROTOCOL_HTTP,
                Rclone.SERVE_PROTOCOL_WEBDAV,
            ),
            serveProtocolOptions.map { it.protocol },
        )
    }

    @Test
    fun detectsPasswordInputTypesOnlyForPasswordVariations() {
        assertTrue(
            isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
        )
        assertTrue(
            isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD),
        )
        assertTrue(
            isPasswordInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
        )
        assertFalse(isPasswordInputType(InputType.TYPE_CLASS_TEXT))
        assertFalse(isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertFalse(isPasswordInputType(InputType.TYPE_CLASS_NUMBER))
        assertFalse(isPasswordInputType(0))
    }
}
