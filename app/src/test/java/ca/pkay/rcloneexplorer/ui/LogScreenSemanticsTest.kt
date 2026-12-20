package ca.pkay.rcloneexplorer.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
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

/**
 * Robolectric composes on the main looper and assertions read default-locale
 * resources; loading tests pump a bounded number of frames to avoid spinning
 * on the indeterminate progress animation.
 */
@RunWith(RobolectricTestRunner::class)
class LogScreenSemanticsTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launch(
        state: LogViewModel.UiState,
        onRetry: () -> Unit = {},
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.showContent {
                    RoundSyncTheme(darkTheme = false) {
                        LogScreen(state = state, onRetry = onRetry)
                    }
                }
            }

    private fun launchLoading(state: LogViewModel.UiState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        LogScreen(state = state, onRetry = {})
                    }
                }
                flushComposeTasks(16)
            }

    private fun ShellHostActivity.mergedNodes() = composeView.semanticsNodes(merged = true)

    private fun ShellHostActivity.relayout() {
        val view = composeView

        fun forceLayout(current: View) {
            current.forceLayout()
            if (current is ViewGroup) {
                for (index in 0 until current.childCount) {
                    forceLayout(current.getChildAt(index))
                }
            }
        }
        forceLayout(view)
        val width = view.measuredWidth
        val height = view.measuredHeight
        if (width > 0 && height > 0) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            view.layout(view.left, view.top, view.left + width, view.top + height)
        }
    }

    private fun ShellHostActivity.texts() = mergedNodes().flatMap { it.textValues() }

    private fun ShellHostActivity.assertHeading(text: String) {
        val node = mergedNodes().firstOrNull { it.hasText(text) }
        assertNotNull("Expected heading text '$text'", node)
        assertTrue(
            "Text '$text' should be marked as a heading",
            node!!.config.contains(SemanticsProperties.Heading),
        )
    }

    @Test
    fun emptyStateShowsTitleAndExplanation() {
        val activity = launch(LogViewModel.UiState(loading = false))
        val texts = activity.texts()
        val emptyTitle = activity.getString(R.string.wave8_activity_empty_title)

        assertTrue(texts.contains(emptyTitle))
        assertTrue(texts.contains(activity.getString(R.string.wave8_activity_empty_message)))
        activity.assertHeading(emptyTitle)
    }

    @Test
    fun loadingStateExposesAccessibleDescription() {
        val activity = launchLoading(LogViewModel.UiState())
        val loadingLabel = activity.getString(R.string.log_loading)

        assertTrue(
            "Loading indicator should expose its label",
            activity.mergedNodes().any { it.contentDescriptions().contains(loadingLabel) },
        )
    }

    @Test
    fun errorStateOffersRetryAction() {
        var retries = 0
        val activity =
            launch(
                LogViewModel.UiState(loading = false, loadFailed = true),
                onRetry = { retries++ },
            )
        val retryLabel = activity.getString(R.string.log_retry)
        val retryNode =
            activity.mergedNodes().firstOrNull { node ->
                node.hasText(retryLabel) && node.config.contains(SemanticsActions.OnClick)
            }

        val errorTitle = activity.getString(R.string.log_error_title)
        assertTrue(activity.texts().contains(errorTitle))
        activity.assertHeading(errorTitle)
        assertNotNull("Retry action should be present in the error state", retryNode)
        retryNode!!.config[SemanticsActions.OnClick].action?.invoke()
        assertEquals(1, retries)
    }

    @Test
    fun entryDetailsRemainSelectableAlongsideTitleRevealAction() {
        val entry = LogEntryUi("Started Sync", "uploaded file", 1L, SyncLog.TYPE_INFO)
        val activity =
            launch(
                LogViewModel.UiState(
                    entries = listOf(entry),
                    loading = false,
                ),
            )
        val texts = activity.texts()
        assertTrue(texts.contains(entry.title))
        assertTrue(texts.contains(entry.details))
        val titleNode = activity.mergedNodes().firstOrNull { it.hasText(entry.title) }
        assertNotNull("Entry title should remain present", titleNode)
        assertTrue(
            "Entry title should retain its reveal action",
            titleNode!!.config.contains(SemanticsActions.OnClick),
        )
    }

    @Test
    @Suppress("LongMethod")
    fun filteredEmptyStateClearActionResetsQueryAndSeverityFilter() {
        val infoEntry = LogEntryUi("Started Sync", "uploaded file", 1L, SyncLog.TYPE_INFO)
        val errorEntry = LogEntryUi("Sync failed", "connection refused", 2L, SyncLog.TYPE_ERROR)
        val activity =
            launch(
                LogViewModel.UiState(
                    entries = listOf(infoEntry, errorEntry),
                    loading = false,
                ),
            )
        val searchField =
            activity.mergedNodes().firstOrNull { node ->
                node.config.contains(SemanticsProperties.EditableText)
            }
        assertNotNull("Search field should be present", searchField)
        val setText = searchField!!.config[SemanticsActions.SetText].action
        assertNotNull("Search field should expose SetText", setText)
        assertTrue(setText!!.invoke(AnnotatedString("missing entry")))
        flushComposeTasks(24)

        val errorsLabel = activity.getString(R.string.log_filter_errors)
        val errorsChip =
            activity.mergedNodes().firstOrNull { node ->
                node.hasText(errorsLabel) && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Errors filter chip should be clickable", errorsChip)
        assertTrue("Errors filter chip click should be handled", errorsChip!!.click())
        flushComposeTasks(24)

        val noResultsTitle = activity.getString(R.string.log_no_results_title)
        val noResultsMessage = activity.getString(R.string.log_no_results_message)
        val clearLabel = activity.getString(R.string.log_clear_filters)
        val emptyNodes = activity.mergedNodes()
        assertTrue(emptyNodes.any { it.hasText(noResultsTitle) })
        activity.assertHeading(noResultsTitle)
        assertTrue(emptyNodes.any { it.hasText(noResultsMessage) })
        assertFalse(emptyNodes.any { it.hasText(infoEntry.title) })
        assertFalse(emptyNodes.any { it.hasText(errorEntry.title) })
        val clearAction =
            emptyNodes.firstOrNull { node ->
                node.hasText(clearLabel) && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Filtered empty state should offer a clear filters action", clearAction)
        assertTrue("Clear filters action click should be handled", clearAction!!.click())
        flushComposeTasks(24)
        activity.relayout()
        flushComposeTasks(24)

        val restoredNodes = activity.mergedNodes()
        val restoredField =
            restoredNodes.firstOrNull { node ->
                node.config.contains(SemanticsProperties.EditableText)
            }
        assertNotNull("Search field should remain present after clearing filters", restoredField)
        assertEquals("", restoredField!!.config[SemanticsProperties.EditableText].text)

        val allLabel = activity.getString(R.string.log_filter_all)
        val allChip =
            restoredNodes.firstOrNull { node ->
                node.hasText(allLabel) && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("All severity chip should be present", allChip)
        assertTrue(
            "Severity filter should reset to All",
            allChip!!.config.contains(SemanticsProperties.Selected) &&
                allChip.config[SemanticsProperties.Selected],
        )
        val errorsChipAfter =
            restoredNodes.firstOrNull { node ->
                node.hasText(errorsLabel) && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Errors severity chip should remain present", errorsChipAfter)
        assertFalse(
            "Errors severity filter should no longer be selected",
            errorsChipAfter!!.config.contains(SemanticsProperties.Selected) &&
                errorsChipAfter.config[SemanticsProperties.Selected],
        )
        assertTrue(restoredNodes.any { it.hasText(infoEntry.title) })
        assertTrue(restoredNodes.any { it.hasText(errorEntry.title) })
        assertFalse(restoredNodes.any { it.hasText(noResultsTitle) })
    }

    @Test
    fun staleEntriesRemainVisibleWithRefreshFailureBanner() {
        val entry = LogEntryUi("Saved entry", "", 1L, SyncLog.TYPE_INFO)
        var retries = 0
        val activity =
            launch(
                LogViewModel.UiState(
                    entries = listOf(entry),
                    loading = false,
                    loadFailed = true,
                ),
                onRetry = { retries++ },
            )
        val texts = activity.texts()
        val retryNode =
            activity.mergedNodes().firstOrNull { node ->
                node.hasText(activity.getString(R.string.log_retry)) &&
                    node.config.contains(SemanticsActions.OnClick)
            }

        assertTrue(texts.contains(entry.title))
        assertTrue(texts.contains(activity.getString(R.string.log_refresh_failed)))
        assertNotNull("Banner retry action should be present", retryNode)
        retryNode!!.config[SemanticsActions.OnClick].action?.invoke()
        assertEquals(1, retries)
    }
}
