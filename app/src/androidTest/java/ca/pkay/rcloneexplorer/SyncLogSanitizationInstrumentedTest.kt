package ca.pkay.rcloneexplorer

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.util.SyncLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncLogSanitizationInstrumentedTest {
    @Test(timeout = 30000)
    fun redactsSensitiveValuesAndSkipsMalformedRows() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(base.cacheDir, "sync-log-sanitize-${System.nanoTime()}")
        check(directory.mkdir())
        val context =
            object : ContextWrapper(base) {
                override fun getFilesDir() = directory
            }
        try {
            assertTrue(SyncLog.getLog(context).isEmpty())
            SyncLog.info(context, "normal title", "safe message")
            SyncLog.error(context, "token title", "authorization: bearer secret")
            SyncLog.info(context, "copy complete", "a".repeat(1500))
            File(directory, "sync.log").appendText("\nnot-json\n{\n")
            val rows = SyncLog.getLog(context)
            assertEquals(3, rows.size)
            assertEquals("copy complete", rows[0].optString(SyncLog.TITLE))
            assertEquals("a".repeat(1024), rows[0].optString(SyncLog.CONTENT))
            assertEquals(SyncLog.TYPE_INFO, rows[0].getInt(SyncLog.TYPE))
            assertTrue(rows[0].getLong(SyncLog.TIMESTAMP) > 0)
            assertEquals("[redacted]", rows[1].optString(SyncLog.TITLE))
            assertEquals("[redacted]", rows[1].optString(SyncLog.CONTENT))
            assertEquals(SyncLog.TYPE_ERROR, rows[1].getInt(SyncLog.TYPE))
            assertEquals("normal title", rows[2].optString(SyncLog.TITLE))
            assertEquals("safe message", rows[2].optString(SyncLog.CONTENT))
            SyncLog.delete(context)
            assertTrue(SyncLog.getLog(context).isEmpty())
            SyncLog.delete(context)
        } finally {
            directory.deleteRecursively()
        }
    }
}
