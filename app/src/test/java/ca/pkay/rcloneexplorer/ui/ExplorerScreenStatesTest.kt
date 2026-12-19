package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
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
class ExplorerScreenStatesTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launch(content: @Composable () -> Unit): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent { content() }
                flushComposeTasks(24)
            }

    @Test
    fun loadingStateExposesProgressIndicatorAndDescription() {
        val activity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(loading = true, initialized = false),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val loadingLabel = activity.getString(R.string.loading)
        assertNotNull(activity.composeView.findTagged(R.id.explorer_loading, merged = false))
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.flatMap { it.contentDescriptions() }.contains(loadingLabel))
        assertTrue(
            "Loading state should expose progress semantics",
            nodes.any { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }

    @Test
    fun emptyStateExposesHeadingAndHint() {
        val activity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(initialized = true, items = emptyList()),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertNotNull(activity.composeView.findTagged(R.id.empty_folder_view, merged = false))
        val emptyTitle = activity.getString(R.string.empty_folder)
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Empty state title should expose heading semantics",
            unmerged.any {
                it.hasText(emptyTitle) && it.config.contains(SemanticsProperties.Heading)
            },
        )
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(activity.getString(R.string.explorer_empty_folder_hint)) },
        )
    }

    @Test
    fun errorStateExposesHeadingAndRetries() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            directoryError = ExplorerDirectoryError.GENERIC,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val errorMessage = activity.getString(R.string.error_getting_dir_content)
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Error state title should expose heading semantics",
            unmerged.any {
                it.hasText(errorMessage) && it.config.contains(SemanticsProperties.Heading)
            },
        )
        val retryLabel = activity.getString(R.string.retry_failed_sync)
        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }
        assertNotNull("Error state should offer retry", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.Refresh), events)
    }
}
