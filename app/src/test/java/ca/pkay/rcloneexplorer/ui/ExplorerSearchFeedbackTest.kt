package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h640dp")
class ExplorerSearchFeedbackTest {
    private val remote = RemoteItem("drive", "drive")
    private val items =
        listOf("a.txt", "b.txt").map { name ->
            FileItem(
                remote,
                name,
                name,
                10L,
                "2026-06-01T00:00:00Z",
                "text/plain",
                false,
                false,
            )
        }

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launch(
        state: ExplorerUiState,
        events: MutableList<ExplorerEvent> = mutableListOf(),
        fontScale: Float = 1f,
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    val currentDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(currentDensity.density, fontScale = fontScale),
                    ) {
                        ExplorerScreen(
                            state = state,
                            onEvent = { events += it },
                            thumbnailParamsProvider = { arrayOf("", "0") },
                        )
                    }
                }
                flushComposeTasks(24)
            }

    private fun mergedNodes(activity: ShellHostActivity): List<SemanticsNode> =
        activity.composeView.semanticsNodes(merged = true)

    private fun assertHeading(
        activity: ShellHostActivity,
        title: String,
    ) {
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Expected heading with text '$title'",
            unmerged.any {
                it.hasText(title) && it.config.contains(SemanticsProperties.Heading)
            },
        )
    }

    private fun clearSearchNode(activity: ShellHostActivity): SemanticsNode? {
        val label = activity.getString(R.string.explorer_clear_search_action)
        return mergedNodes(activity).firstOrNull { it.hasText(label) }
    }

    private fun assertVisibleWithinWidth(
        activity: ShellHostActivity,
        node: SemanticsNode,
        label: String,
    ) {
        val root = activity.composeView.semanticsNodes().first()
        val bounds = node.boundsInRoot
        assertTrue(
            "$label should have positive size: $bounds",
            bounds.width > 0f && bounds.height > 0f,
        )
        assertTrue(
            "$label should stay within root width: $bounds vs ${root.boundsInRoot}",
            bounds.left >= root.boundsInRoot.left - 1f &&
                bounds.right <= root.boundsInRoot.right + 1f,
        )
    }

    @Test
    fun noSearchResultsShowsQueryAwareTitleAndClearSearchAction() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = emptyList(),
                        searchMode = true,
                        searchString = "task",
                    ),
                events = events,
            )
        assertNotNull(activity.composeView.findTagged(R.id.no_search_results_view, merged = false))
        assertHeading(activity, "No results for “task”")
        val merged = mergedNodes(activity)
        assertTrue(
            "No-results hint should remain visible",
            merged.any { it.hasText(activity.getString(R.string.explorer_no_search_results_hint)) },
        )
        val clear = clearSearchNode(activity)
        assertNotNull("No-results state should offer Clear search", clear)
        assertEquals(Role.Button, clear!!.config[SemanticsProperties.Role])
        assertTrue(clear.click())
        assertEquals(
            listOf<ExplorerEvent>(ExplorerEvent.SearchClearClicked(queryEmpty = false)),
            events,
        )
    }

    @Test
    fun emptyFolderKeepsExistingCopyAndHidesClearSearchAction() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(
                state = ExplorerUiState(initialized = true, items = emptyList()),
                events = events,
            )
        assertNotNull(activity.composeView.findTagged(R.id.empty_folder_view, merged = false))
        assertHeading(activity, activity.getString(R.string.empty_folder))
        val merged = mergedNodes(activity)
        assertTrue(
            merged.any { it.hasText(activity.getString(R.string.explorer_empty_folder_hint)) },
        )
        val clearLabel = activity.getString(R.string.explorer_clear_search_action)
        assertTrue(
            "Empty folders should not offer Clear search",
            merged.none { it.hasText(clearLabel) },
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun errorStateDoesNotExposeClearSearchAction() {
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        searchMode = true,
                        searchString = "task",
                        directoryError = ExplorerDirectoryError.GENERIC,
                    ),
            )
        assertNotNull(activity.composeView.findTagged(R.id.explorer_error, merged = false))
        val merged = mergedNodes(activity)
        val clearLabel = activity.getString(R.string.explorer_clear_search_action)
        assertTrue(
            "Error states should not offer Clear search",
            merged.none { it.hasText(clearLabel) },
        )
        assertTrue(merged.none { it.hasText("No results for “task”") })
    }

    @Test
    fun normalAndEmptyQueryHeadersKeepOriginalCounts() {
        val normal = launch(state = ExplorerUiState(initialized = true, items = items))
        val normalTexts = mergedNodes(normal).flatMap { it.textValues() }
        assertTrue(normalTexts.any { it == "2 items" })
        assertTrue(normalTexts.none { it.contains(" for ") })

        val emptyQuery =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = items,
                        searchMode = true,
                        searchString = "",
                    ),
            )
        val emptyQueryTexts = mergedNodes(emptyQuery).flatMap { it.textValues() }
        assertTrue(emptyQueryTexts.any { it == "2 results" })
        assertTrue(emptyQueryTexts.none { it.contains(" for ") })
    }

    @Test
    fun searchHeaderIncludesQueryWhenPresent() {
        val events = mutableListOf<ExplorerEvent>()
        val queried =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = items,
                        searchMode = true,
                        searchString = "task",
                    ),
                events = events,
            )
        val queriedTexts = mergedNodes(queried).flatMap { it.textValues() }
        assertTrue(queriedTexts.any { it == "2 results for “task”" })
        assertTrue(queriedTexts.none { it == "2 results" })
        val sort = queried.composeView.findTagged(R.id.action_sort)
        assertNotNull("Sort control should remain available in search mode", sort)
        assertTrue(sort!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.SortDialogRequested), events)

        val whitespace =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = items,
                        searchMode = true,
                        searchString = "   ",
                    ),
            )
        val whitespaceTexts = mergedNodes(whitespace).flatMap { it.textValues() }
        assertTrue(whitespaceTexts.any { it == "2 results for “   ”" })
    }

    @Test
    fun emptyQueryUsesExistingNoResultsCopyAndExitsSearch() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = emptyList(),
                        searchMode = true,
                        searchString = "",
                    ),
                events = events,
            )
        assertNotNull(activity.composeView.findTagged(R.id.no_search_results_view, merged = false))
        assertHeading(activity, activity.getString(R.string.no_search_results))
        val merged = mergedNodes(activity)
        assertTrue(merged.any { it.hasText(activity.getString(R.string.no_search_results)) })
        val clear = clearSearchNode(activity)
        assertNotNull("Empty-query no-results state should offer Clear search", clear)
        assertTrue(clear!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.SearchToggled(queryEmpty = true)), events)
    }

    @Test
    fun whitespaceQueryShowsQueryAwareTitleAndClearsQuery() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = emptyList(),
                        searchMode = true,
                        searchString = "   ",
                    ),
                events = events,
            )
        assertHeading(activity, "No results for “   ”")
        val merged = mergedNodes(activity)
        assertTrue(
            "Whitespace query should keep the no-results hint",
            merged.any { it.hasText(activity.getString(R.string.explorer_no_search_results_hint)) },
        )
        val clear = clearSearchNode(activity)
        assertNotNull("Whitespace no-results state should offer Clear search", clear)
        assertTrue(clear!!.click())
        assertEquals(
            listOf<ExplorerEvent>(ExplorerEvent.SearchClearClicked(queryEmpty = false)),
            events,
        )
    }

    @Test
    fun longQueryRendersInNoResultsEmptyState() {
        val longQuery = "quarterly report ".repeat(20).trim()
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = emptyList(),
                        searchMode = true,
                        searchString = longQuery,
                    ),
                events = events,
            )
        val expectedTitle =
            activity.getString(R.string.explorer_no_search_results_for_query, longQuery)
        assertTrue("Expected long query title", expectedTitle.length > 100)
        assertHeading(activity, expectedTitle)
        val clear = clearSearchNode(activity)
        assertNotNull("Long no-results state should offer Clear search", clear)
        assertTrue(clear!!.click())
        assertEquals(
            listOf<ExplorerEvent>(ExplorerEvent.SearchClearClicked(queryEmpty = false)),
            events,
        )
    }

    @Test
    fun longQueryRendersInSearchHeader() {
        val longQuery = "quarterly report ".repeat(20).trim()
        val activity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = items.take(1),
                        searchMode = true,
                        searchString = longQuery,
                    ),
            )
        val expectedHeader = "1 result for “$longQuery”"
        val texts = mergedNodes(activity).flatMap { it.textValues() }
        assertTrue(
            "Long query should be included in the result count",
            texts.any { it == expectedHeader },
        )
        assertNotNull(activity.composeView.findTagged(R.id.action_sort))
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun compactLargeFontSearchStatesKeepActionsAndHeadingsAccessible() {
        val longQuery = "quarterly report ".repeat(12).trim()
        val events = mutableListOf<ExplorerEvent>()
        val emptyActivity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = emptyList(),
                        searchMode = true,
                        searchString = longQuery,
                    ),
                events = events,
                fontScale = 2f,
            )
        assertNotNull(
            emptyActivity.composeView.findTagged(R.id.no_search_results_view, merged = false),
        )
        val emptyTitle =
            emptyActivity.getString(R.string.explorer_no_search_results_for_query, longQuery)
        assertHeading(emptyActivity, emptyTitle)
        val clear = clearSearchNode(emptyActivity)
        assertNotNull("Compact no-results state should expose Clear search", clear)
        val clearNode = clear!!
        assertEquals(Role.Button, clearNode.config[SemanticsProperties.Role])
        assertVisibleWithinWidth(emptyActivity, clearNode, "Clear search action")
        assertTrue(clearNode.click())
        assertEquals(
            listOf<ExplorerEvent>(ExplorerEvent.SearchClearClicked(queryEmpty = false)),
            events,
        )

        val headerActivity =
            launch(
                state =
                    ExplorerUiState(
                        initialized = true,
                        items = items.take(1),
                        searchMode = true,
                        searchString = longQuery,
                    ),
                fontScale = 2f,
            )
        val expectedHeader = "1 result for “$longQuery”"
        val headerNode = mergedNodes(headerActivity).firstOrNull { it.hasText(expectedHeader) }
        assertNotNull("Compact header should keep the query-aware result count", headerNode)
        assertVisibleWithinWidth(headerActivity, headerNode!!, "Search result count")
        assertNotNull(headerActivity.composeView.findTagged(R.id.action_sort))
    }
}
