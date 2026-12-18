package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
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
class ShareDestinationScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(
        state: ShareDestinationUiState,
        onEvent: (ShareDestinationEvent) -> Unit = {},
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        ShareDestinationScreen(
                            state = state,
                            onEvent = onEvent,
                        )
                    }
                }
                flushComposeTasks(24)
            }

    @Test
    fun initialLoadingExposesAccessibleProgress() {
        val activity =
            launchScreen(
                ShareDestinationUiState(loading = true, initialized = false),
            )
        val loadingLabel = activity.getString(R.string.loading)
        val descriptions =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.contentDescriptions() }

        assertTrue(
            "Uninitialized share destination loading should expose accessible progress",
            descriptions.contains(loadingLabel),
        )
    }

    @Test
    fun breadcrumbsExposeHeadingCurrentLocationAndRootNavigation() {
        var event: ShareDestinationEvent? = null
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = "folder",
                breadcrumbs =
                    listOf(
                        ShareBreadcrumb("drive", "//drive"),
                        ShareBreadcrumb("folder", "folder"),
                    ),
                initialized = true,
            )
        val activity = launchScreen(state) { event = it }
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        val merged = activity.composeView.semanticsNodes(merged = true)

        assertTrue(
            "Breadcrumb row should expose heading semantics",
            unmerged.any { it.config.contains(SemanticsProperties.Heading) },
        )
        val rootNode =
            merged.firstOrNull { node ->
                node.hasText("drive") && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Root breadcrumb should be clickable", rootNode)
        assertFalse(rootNode!!.config.contains(SemanticsProperties.Selected))
        assertTrue(rootNode.click())
        assertEquals(ShareDestinationEvent.BreadcrumbClicked("//drive"), event)

        val currentNode = merged.firstOrNull { it.hasText("folder") }
        assertNotNull("Current breadcrumb should be visible", currentNode)
        assertTrue(currentNode!!.config.contains(SemanticsProperties.Selected))
        assertEquals(
            activity.getString(R.string.agent1_breadcrumb_current_location),
            currentNode.config[SemanticsProperties.StateDescription],
        )
        assertTrue(
            "Idle share destination pull-to-refresh must not expose phantom progress semantics",
            merged.none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }
}
