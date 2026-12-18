package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RemoteFolderPickerScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(
        state: RemoteFolderPickerViewModel.UiState,
        fallbackBreadcrumb: RemoteFolderPickerBreadcrumb? = null,
        onEvent: (RemoteFolderPickerEvent) -> Unit = {},
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        RemoteFolderPickerScreen(
                            state = state,
                            onEvent = onEvent,
                            thumbnailParamsProvider = { arrayOf("", "0") },
                            fallbackBreadcrumb = fallbackBreadcrumb,
                        )
                    }
                }
                flushComposeTasks(24)
            }

    @Test
    fun breadcrumbsExposeHeadingCurrentLocationAndRootNavigation() {
        var clickedPath: String? = null
        val state =
            RemoteFolderPickerViewModel.UiState(
                initialized = true,
                currentPath = "//drive/folder",
                breadcrumbs =
                    listOf(
                        RemoteFolderPickerBreadcrumb("My Drive", "//drive"),
                        RemoteFolderPickerBreadcrumb("folder", "//drive/folder"),
                    ),
            )
        val activity =
            launchScreen(state) { event ->
                if (event is RemoteFolderPickerEvent.BreadcrumbClicked) {
                    clickedPath = event.path
                }
            }
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        val merged = activity.composeView.semanticsNodes(merged = true)

        assertTrue(
            "Breadcrumb row should expose heading semantics",
            unmerged.any { it.config.contains(SemanticsProperties.Heading) },
        )
        val rootNode =
            merged.firstOrNull { node ->
                node.hasText("My Drive") && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Root breadcrumb should be clickable", rootNode)
        assertFalse(rootNode!!.config.contains(SemanticsProperties.Selected))
        assertTrue(rootNode.click())
        assertEquals("//drive", clickedPath)

        val currentLocation = activity.getString(R.string.agent1_breadcrumb_current_location)
        val currentNode = merged.firstOrNull { it.hasText("folder") }
        assertNotNull("Current breadcrumb should be visible", currentNode)
        assertTrue(currentNode!!.config.contains(SemanticsProperties.Selected))
        assertEquals(currentLocation, currentNode.config[SemanticsProperties.StateDescription])
        assertTrue(
            "Idle remote picker pull-to-refresh must not expose phantom progress semantics",
            merged.none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }

    @Test
    fun fallbackBreadcrumbShowsRemoteRootBeforeStateProvidesCrumbs() {
        val state =
            RemoteFolderPickerViewModel.UiState(
                initialized = true,
                currentPath = "//drive",
            )
        val activity =
            launchScreen(
                state = state,
                fallbackBreadcrumb = RemoteFolderPickerBreadcrumb("Drive", "//drive"),
            )
        val rootNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Drive") && it.config.contains(SemanticsActions.OnClick) }

        assertNotNull("Fallback root breadcrumb should be visible", rootNode)
        assertTrue(rootNode!!.config.contains(SemanticsProperties.Selected))
    }

    @Test
    fun initialLoadingExposesAccessibleProgress() {
        val activity =
            launchScreen(
                RemoteFolderPickerViewModel.UiState(loading = true, initialized = false),
            )
        val loadingLabel = activity.getString(R.string.loading)
        val descriptions =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.contentDescriptions() }

        assertTrue(
            "Uninitialized picker loading should expose accessible progress",
            descriptions.contains(loadingLabel),
        )
    }

    @Test
    fun currentBreadcrumbClickStillDispatchesItsCanonicalPath() {
        var clickedPath: String? = null
        val state =
            RemoteFolderPickerViewModel.UiState(
                initialized = true,
                currentPath = "//drive",
                breadcrumbs = listOf(RemoteFolderPickerBreadcrumb("Drive", "//drive")),
            )
        val activity =
            launchScreen(state) { event ->
                if (event is RemoteFolderPickerEvent.BreadcrumbClicked) {
                    clickedPath = event.path
                }
            }
        val rootNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Drive") && it.config.contains(SemanticsActions.OnClick) }

        assertNotNull(rootNode)
        assertTrue(rootNode!!.click())
        assertEquals("//drive", clickedPath)
    }
}
