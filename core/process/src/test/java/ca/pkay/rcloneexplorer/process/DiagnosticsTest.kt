package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsTest {
    @Test fun sensitiveRecordsAreDroppedAsAUnit() {
        listOf(
            "http_proxy=https://user:pass@example.invalid",
            "Authorization: Bearer value", "Cookie: session=value", "--rc-pass value",
            "intent content://private/document", "path /private name/entry",
            """{"access_token":"value"}""", "message\nToken: private"
        ).forEach { assertEquals("[redacted]", Diagnostics.sanitize(it)) }
        assertEquals("one\ntwo", Diagnostics.sanitize("one\ntwo"))
        assertEquals("Exit 6", Diagnostics.sanitize("Exit 6"))
    }
}
