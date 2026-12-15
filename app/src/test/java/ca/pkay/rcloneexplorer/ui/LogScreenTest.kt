package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.SyncLog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogScreenTest {
    @Test
    fun mapsStoredLogEntryToImmutableRow() {
        val entry =
            JSONObject()
                .put(SyncLog.TITLE, "Sync finished")
                .put(SyncLog.CONTENT, "Details")
                .put(SyncLog.TIMESTAMP, 1234L)
                .put(SyncLog.TYPE, SyncLog.TYPE_ERROR)
        assertEquals(
            LogEntryUi(
                title = "Sync finished",
                details = "Details",
                timestamp = 1234L,
                type = SyncLog.TYPE_ERROR,
            ),
            logEntryUi(entry),
        )
    }

    @Test
    fun missingLogFieldsUseLegacyDefaults() {
        val row = logEntryUi(JSONObject())
        assertEquals("", row.title)
        assertEquals("", row.details)
        assertEquals(-1L, row.timestamp)
        assertEquals(-1, row.type)
    }

    @Test
    fun logIconsMatchLegacyTypes() {
        assertEquals(R.drawable.ic_twotone_error_24, logIconRes(SyncLog.TYPE_ERROR))
        assertEquals(R.drawable.ic_twotone_info_24, logIconRes(SyncLog.TYPE_INFO))
        assertEquals(0, logIconRes(-1))
    }

    @Test
    fun missingTimestampHasNoDateOrDetailedToast() {
        assertEquals("", logDateLabel(-1L) { _ -> "should not be used" })
        assertEquals("5 minutes ago", logDateLabel(1000L) { "5 minutes ago" })
        assertNull(formatLogTimestamp(-1L))
        assertNotNull(formatLogTimestamp(0L))
    }

    @Test
    fun titleRevealActionShowsFullTruncatedTitle() {
        val longTitle =
            "A very long log title that is truncated in the row but must be shown in full when revealed"
        var revealed: String? = null
        logTitleRevealAction(longTitle) { revealed = it }.invoke()
        assertEquals(longTitle, revealed)
    }

    @Test
    fun titleRevealActionIgnoresBlankTitle() {
        var revealed: String? = null
        logTitleRevealAction("   ") { revealed = it }.invoke()
        assertNull(revealed)
    }

    @Test
    fun viewModelRefreshPublishesEntriesAndEmptyState() {
        val entries =
            listOf(
                LogEntryUi("newest", "first", 2L, SyncLog.TYPE_ERROR),
                LogEntryUi("older", "second", 1L, SyncLog.TYPE_INFO),
            )
        val viewModel = LogViewModel { entries }
        assertEquals(emptyList<LogEntryUi>(), viewModel.state.value.entries)
        viewModel.refresh()
        assertEquals(entries, viewModel.state.value.entries)
        val emptyViewModel = LogViewModel { emptyList() }
        emptyViewModel.refresh()
        assertTrue(
            emptyViewModel.state.value.entries
                .isEmpty(),
        )
    }
}
