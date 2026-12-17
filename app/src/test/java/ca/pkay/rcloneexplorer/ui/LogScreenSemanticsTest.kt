package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsActions
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import ca.pkay.rcloneexplorer.util.SyncLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogScreenSemanticsTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launch(
        state: LogViewModel.UiState,
        onRetry: (() -> Unit)? = null,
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

    private fun ShellHostActivity.mergedNodes() = composeView.semanticsNodes(merged = true)

    private fun ShellHostActivity.texts() = mergedNodes().flatMap { it.textValues() }

    @Test
    fun emptyStateShowsTitleAndExplanation() {
        val activity = launch(LogViewModel.UiState(loading = false))
        val texts = activity.texts()

        assertTrue(texts.contains(activity.getString(R.string.log_empty_title)))
        assertTrue(texts.contains(activity.getString(R.string.log_empty_message)))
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

        assertTrue(
            activity.texts().contains(activity.getString(R.string.log_error_title)),
        )
        assertNotNull("Retry action should be present in the error state", retryNode)
        retryNode!!.config[SemanticsActions.OnClick].action?.invoke()
        assertEquals(1, retries)
    }

    @Test
    fun staleEntriesRemainVisibleWithRefreshFailureBanner() {
        val entry = LogEntryUi("Saved entry", "", 1L, SyncLog.TYPE_INFO)
        val activity =
            launch(
                LogViewModel.UiState(
                    entries = listOf(entry),
                    loading = false,
                    loadFailed = true,
                ),
                onRetry = {},
            )
        val texts = activity.texts()

        assertTrue(texts.contains(entry.title))
        assertTrue(texts.contains(activity.getString(R.string.log_refresh_failed)))
        assertTrue(texts.contains(activity.getString(R.string.log_retry)))
    }
}
