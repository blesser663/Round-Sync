package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w640dp-h240dp")
class ExplorerStateScrollTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launch(
        fontScale: Float = 2f,
        content: @Composable () -> Unit,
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
                        RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                            content()
                        }
                    }
                }
                flushComposeTasks(24)
            }

    private fun scrollableNode(activity: ShellHostActivity) =
        activity.composeView
            .semanticsNodes()
            .firstOrNull {
                it.config.contains(SemanticsActions.ScrollBy) &&
                    it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
            }

    private fun assertScrollsToEnd(activity: ShellHostActivity) {
        val scrollable = scrollableNode(activity)
        assertNotNull("State content must expose a vertical scroll container", scrollable)
        val range = scrollable!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(
            "State content should overflow a compact landscape viewport with large fonts",
            range.maxValue() > 0f,
        )
        val scrolled = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        assertTrue("ScrollBy should scroll state content to its end", scrolled == true)
        flushComposeTasks(12)
        val scrolledRange =
            scrollableNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Scrolled state position should move past the top", scrolledRange.value() > 0f)
    }

    @Test
    fun explorerEmptyAndErrorStatesScrollToReachContentInCompactLandscape() {
        val emptyActivity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(initialized = true, items = emptyList()),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertScrollsToEnd(emptyActivity)
        assertTrue(
            emptyActivity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(emptyActivity.getString(R.string.empty_folder)) },
        )

        val events = mutableListOf<ExplorerEvent>()
        val errorActivity =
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
        assertScrollsToEnd(errorActivity)
        val retryNode =
            errorActivity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(errorActivity.getString(R.string.retry_failed_sync)) }
        assertNotNull("Retry action should remain reachable after scrolling", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.Refresh), events)
    }

    @Test
    fun remotePickerEmptyAndErrorStatesScrollToReachContentInCompactLandscape() {
        val emptyActivity =
            launch {
                RemoteFolderPickerScreen(
                    state =
                        RemoteFolderPickerViewModel.UiState(
                            initialized = true,
                            currentPath = "//drive",
                            breadcrumbs =
                                listOf(RemoteFolderPickerBreadcrumb("My Drive", "//drive")),
                        ),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertScrollsToEnd(emptyActivity)
        assertTrue(
            emptyActivity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(emptyActivity.getString(R.string.empty_folder)) },
        )

        val events = mutableListOf<RemoteFolderPickerEvent>()
        val errorActivity =
            launch {
                RemoteFolderPickerScreen(
                    state =
                        RemoteFolderPickerViewModel.UiState(
                            initialized = true,
                            currentPath = "//drive",
                            breadcrumbs =
                                listOf(RemoteFolderPickerBreadcrumb("My Drive", "//drive")),
                            directoryError = true,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertScrollsToEnd(errorActivity)
        val retryNode =
            errorActivity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(errorActivity.getString(R.string.retry_failed_sync)) }
        assertNotNull("Picker retry action should remain reachable after scrolling", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<RemoteFolderPickerEvent>(RemoteFolderPickerEvent.Refresh), events)
    }
}
