package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import ca.pkay.rcloneexplorer.util.SyncLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class LogActivityHistoryTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun utcMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
    ): Long =
        Calendar
            .getInstance(TimeZone.getTimeZone("UTC"))
            .apply {
                clear()
                set(year, month, day, hour, 0, 0)
            }.timeInMillis

    private fun entry(
        title: String,
        details: String = "",
        timestamp: Long,
        type: Int = SyncLog.TYPE_INFO,
    ) = LogEntryUi(title = title, details = details, timestamp = timestamp, type = type)

    @Test
    fun groupsEntriesByCalendarDayWithUndatedLastAndNewestFirst() {
        val now = utcMillis(2026, Calendar.DECEMBER, 18, 15)
        val today = utcMillis(2026, Calendar.DECEMBER, 18, 10)
        val yesterday = utcMillis(2026, Calendar.DECEMBER, 17, 22)
        val older = utcMillis(2026, Calendar.DECEMBER, 10, 8)
        val entries =
            listOf(
                entry("Undated", timestamp = -1L),
                entry("Older", timestamp = older),
                entry("Yesterday", timestamp = yesterday),
                entry("Today newest", timestamp = today),
                entry("Today older", timestamp = today - 60_000L),
            )

        val groups =
            groupLogEntries(
                entries = entries,
                nowMillis = now,
                labels =
                    LogDayLabels(
                        today = "Today",
                        yesterday = "Yesterday",
                        undated = "Undated",
                    ),
                locale = Locale.US,
                timeZone = TimeZone.getTimeZone("UTC"),
            )

        assertEquals(listOf("Today", "Yesterday", "Dec 10, 2026", "Undated"), groups.map { it.label })
        assertEquals(
            listOf("Today newest", "Today older"),
            groups[0].items.map { it.entry.title },
        )
        assertEquals(listOf("Yesterday"), groups[1].items.map { it.entry.title })
        assertEquals(listOf("Older"), groups[2].items.map { it.entry.title })
        assertEquals(listOf("Undated"), groups[3].items.map { it.entry.title })
        val itemKeys = groups.flatMap { group -> group.items.map { it.key } }
        assertEquals(itemKeys.size, itemKeys.toSet().size)
    }

    @Test
    fun olderDateLabelsUseLocaleAwareDateFormat() {
        val now = utcMillis(2026, Calendar.DECEMBER, 18, 15)
        val older = utcMillis(2024, Calendar.MARCH, 5, 9)
        val zone = TimeZone.getTimeZone("UTC")
        val expectedUs =
            DateFormat
                .getDateInstance(DateFormat.MEDIUM, Locale.US)
                .apply { timeZone = zone }
                .format(Date(older))
        val expectedGermany =
            DateFormat
                .getDateInstance(DateFormat.MEDIUM, Locale.GERMANY)
                .apply { timeZone = zone }
                .format(Date(older))

        val usGroups =
            groupLogEntries(
                entries = listOf(entry("Older", timestamp = older)),
                nowMillis = now,
                labels =
                    LogDayLabels(
                        today = "Today",
                        yesterday = "Yesterday",
                        undated = "Undated",
                    ),
                locale = Locale.US,
                timeZone = zone,
            )
        val germanyGroups =
            groupLogEntries(
                entries = listOf(entry("Older", timestamp = older)),
                nowMillis = now,
                labels =
                    LogDayLabels(
                        today = "Heute",
                        yesterday = "Gestern",
                        undated = "Undatiert",
                    ),
                locale = Locale.GERMANY,
                timeZone = zone,
            )

        assertEquals(expectedUs, usGroups.single().label)
        assertEquals(expectedGermany, germanyGroups.single().label)
        assertFalse(usGroups.single().label == "Today")
    }

    @Test
    fun previewAndTitleHelpersUseStoredContentWithoutInventingStats() {
        assertEquals(
            "First line with spaces",
            logEntryPreview("  First line   with spaces \nsecond line"),
        )
        assertEquals("", logEntryPreview(" \n \t "))
        assertEquals("Sync finished", logEntryTitle("  Sync finished  ", "ignored"))
        assertEquals("Fallback title", logEntryTitle("   ", "Fallback title\nmore"))
        assertFalse(logEntryNeedsFullDetails("Single short line"))
        assertTrue(logEntryNeedsFullDetails("First line\nSecond line"))
        assertTrue(logEntryNeedsFullDetails("x".repeat(LOG_PREVIEW_MAX_CHARS + 1)))
    }

    @Test
    fun rowPositionsMapToSingleAndGroupEdges() {
        assertEquals(LogRowPosition.SINGLE, logRowPosition(0, 1))
        assertEquals(LogRowPosition.FIRST, logRowPosition(0, 2))
        assertEquals(LogRowPosition.LAST, logRowPosition(1, 2))
        assertEquals(LogRowPosition.MIDDLE, logRowPosition(1, 3))
        assertEquals(LogRowPosition.LAST, logRowPosition(2, 3))
    }

    @Test
    fun statusLabelsCoverErrorInfoAndUnknownTypes() {
        assertEquals(R.string.wave8_activity_status_error, logStatusLabelRes(SyncLog.TYPE_ERROR))
        assertEquals(R.string.wave8_activity_status_info, logStatusLabelRes(SyncLog.TYPE_INFO))
        assertEquals(null, logStatusLabelRes(-1))
    }

    private fun launch(state: LogViewModel.UiState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.showContent {
                    RoundSyncTheme(darkTheme = false) {
                        LogScreen(state = state, onRetry = {})
                    }
                }
            }

    private fun ShellHostActivity.mergedNodes() = composeView.semanticsNodes(merged = true)

    @Test
    fun screenShowsDayHeadings() {
        val now = System.currentTimeMillis()
        val yesterday =
            Calendar
                .getInstance()
                .apply {
                    timeInMillis = now
                    add(Calendar.DAY_OF_YEAR, -1)
                }.timeInMillis
        val activity =
            launch(
                LogViewModel.UiState(
                    entries =
                        listOf(
                            entry("Documents backup", timestamp = now),
                            entry("Project mirror", timestamp = yesterday, type = SyncLog.TYPE_ERROR),
                        ),
                    loading = false,
                ),
            )
        val nodes = activity.mergedNodes()
        listOf(
            activity.getString(R.string.wave8_activity_today),
            activity.getString(R.string.wave8_activity_yesterday),
        ).forEach { heading ->
            val node = nodes.firstOrNull { node -> node.textValues().contains(heading) }
            assertNotNull("Expected day heading '$heading'", node)
            assertTrue(node!!.config.contains(SemanticsProperties.Heading))
        }
    }

    @Test
    fun rowExpandsAndCollapsesWithAccessibleSemantics() {
        val now = System.currentTimeMillis()
        val activity =
            launch(
                LogViewModel.UiState(
                    entries =
                        listOf(
                            entry(
                                title = "Documents backup",
                                details = "First preview line\nSecond detail line",
                                timestamp = now,
                            ),
                        ),
                    loading = false,
                ),
            )
        val collapseNode =
            activity.mergedNodes().firstOrNull { node ->
                node.contentDescriptions().contains(activity.getString(R.string.wave8_activity_show_details)) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Expected expandable row with Show run details", collapseNode)
        assertEquals(
            activity.getString(R.string.wave8_activity_collapsed),
            collapseNode!!.config[SemanticsProperties.StateDescription],
        )
        assertTrue(collapseNode.textValues().contains("First preview line"))
        assertFalse(
            activity.mergedNodes().any { node ->
                node.textValues().contains("Second detail line")
            },
        )

        collapseNode.config[SemanticsActions.OnClick].action?.invoke()
        flushComposeTasks()

        val expandedNode =
            activity.mergedNodes().firstOrNull { node ->
                node.contentDescriptions().contains(activity.getString(R.string.wave8_activity_hide_details)) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Expected expanded row with Hide run details", expandedNode)
        assertEquals(
            activity.getString(R.string.wave8_activity_expanded),
            expandedNode!!.config[SemanticsProperties.StateDescription],
        )
        assertTrue(
            activity.mergedNodes().any { node ->
                node.textValues().contains("First preview line\nSecond detail line")
            },
        )
    }

    @Test
    fun undatedEntryRendersUnderUndatedHeading() {
        val activity =
            launch(
                LogViewModel.UiState(
                    entries = listOf(entry("Unknown time", "details", timestamp = -1L)),
                    loading = false,
                ),
            )
        val undated = activity.getString(R.string.wave8_activity_undated)
        val heading = activity.mergedNodes().firstOrNull { it.textValues().contains(undated) }
        assertNotNull(heading)
        assertTrue(heading!!.config.contains(SemanticsProperties.Heading))
    }
}
