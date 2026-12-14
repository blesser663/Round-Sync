package ca.pkay.rcloneexplorer

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.util.SyncLog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncLogTest {
    @Test
    fun skipsBrokenRowsAndKeepsNewestFirst() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(base.cacheDir, "sync-log-test-${System.nanoTime()}")
        check(directory.mkdir())
        val context = object : ContextWrapper(base) {
            override fun getFilesDir() = directory
        }
        try {
            assertTrue(SyncLog.getLog(context).isEmpty())
            SyncLog.info(context, "first", "one\ntwo")
            File(directory, "sync.log").appendText("\n{")
            SyncLog.error(context, "second", "failure")
            val rows = SyncLog.getLog(context)
            assertEquals(listOf("second", "first"), rows.map { it.getString(SyncLog.TITLE) })
            assertEquals("one\ntwo", rows.last().getString(SyncLog.CONTENT))
            SyncLog.delete(context)
            assertTrue(SyncLog.getLog(context).isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }
}
