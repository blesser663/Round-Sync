package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.util.SyncLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave8LogUiTest {
    private val info = LogEntryUi("Started Sync", "uploaded file", 10L, SyncLog.TYPE_INFO)
    private val error = LogEntryUi("Sync failed", "connection refused", 20L, SyncLog.TYPE_ERROR)

    @Test
    fun filterLogEntriesMatchesSeverityAndSearchAcrossTitleAndDetails() {
        val entries = listOf(info, error)

        assertEquals(entries, filterLogEntries(entries, query = "", filter = LogSeverityFilter.ALL))
        assertEquals(listOf(error), filterLogEntries(entries, query = "", filter = LogSeverityFilter.ERRORS))
        assertEquals(listOf(info), filterLogEntries(entries, query = "", filter = LogSeverityFilter.INFO))
        assertEquals(
            listOf(error),
            filterLogEntries(entries, query = "  CONNECTION ", filter = LogSeverityFilter.ALL),
        )
        assertEquals(
            listOf(info),
            filterLogEntries(entries, query = "started", filter = LogSeverityFilter.ALL),
        )
        assertTrue(filterLogEntries(entries, query = "missing", filter = LogSeverityFilter.ALL).isEmpty())
    }

    @Test
    fun formatLogEntryForCopyIncludesTimestampAndDetailsOnlyWhenPresent() {
        assertEquals(
            "Started Sync\n10:00\nuploaded file",
            formatLogEntryForCopy(info, "10:00"),
        )
        assertEquals("Started Sync", formatLogEntryForCopy(info.copy(details = ""), null))
    }
}
