package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RemoteDestinationScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(state: RemoteDestinationUiState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        RemoteDestinationScreen(state = state, onEvent = {})
                    }
                }
                flushComposeTasks(24)
            }

    @Test
    fun initialLoadingExposesAccessibleProgress() {
        val activity =
            launchScreen(
                RemoteDestinationUiState(loading = true, initialized = false),
            )
        val loadingLabel = activity.getString(R.string.loading)
        val descriptions =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.contentDescriptions() }

        assertTrue(
            "Uninitialized destination loading should expose accessible progress",
            descriptions.contains(loadingLabel),
        )
    }

    @Test
    fun idleDestinationDoesNotExposePhantomRefreshProgress() {
        val activity =
            launchScreen(
                RemoteDestinationUiState(initialized = true),
            )
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Idle destination pull-to-refresh must not expose phantom progress semantics",
            nodes.none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }
}
