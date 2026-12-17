package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsActions
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w1200dp-h800dp")
class ShareRemotesResponsiveLayoutTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @Test
    fun remoteListIsCappedAndCenteredOnWideScreens() {
        val remote = RemoteListItem("alpha", 0, "Local Disk", "Alpha")
        val activity =
            Robolectric
                .buildActivity(ShellHostActivity::class.java)
                .setup()
                .get()
                .also { activity ->
                    activity.composeView.setContent {
                        RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                            ShareRemotesScreen(
                                state =
                                    RemoteListViewModel.UiState(
                                        loading = false,
                                        configFileCreated = true,
                                        allRemotes = listOf(remote),
                                        remotes = listOf(remote),
                                    ),
                                onRemoteClick = {},
                            )
                        }
                    }
                    flushComposeTasks(24)
                }

        val density = activity.resources.displayMetrics.density
        val row =
            activity.composeView
                .semanticsNodes(merged = true)
                .first { it.hasText("Alpha") && it.config.contains(SemanticsActions.OnClick) }
        val bounds = row.boundsInRoot
        val maxRowWidth = (ListContentMaxWidth.value - 2 * 14f) * density + 1f

        assertTrue(
            "Share remote rows should use the shared list width cap, was ${bounds.width / density}dp",
            bounds.width <= maxRowWidth,
        )
        val viewWidth = activity.composeView.width
        assertTrue(
            "Share remote rows should remain centered on wide screens, bounds=$bounds, viewWidth=$viewWidth",
            abs(bounds.left - (viewWidth - bounds.right)) <= 1f,
        )
    }
}
