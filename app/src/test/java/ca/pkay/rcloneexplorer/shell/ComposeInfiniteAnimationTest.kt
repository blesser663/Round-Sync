package ca.pkay.rcloneexplorer.shell

import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ComposeInfiniteAnimationTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    @Test
    fun indeterminateLoadingAnimationDoesNotBlockLaterActivitySetup() {
        val loadingActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()
        loadingActivity.showContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                RoundSyncLoadingState(label = "Loading")
            }
        }
        val loadingLabels =
            loadingActivity.composeView
                .semanticsNodes(merged = true)
                .mapNotNull { node ->
                    if (node.config.contains(SemanticsProperties.ContentDescription)) {
                        node.config[SemanticsProperties.ContentDescription].firstOrNull()
                    } else {
                        null
                    }
                }
        assertTrue(
            "Initial loading state should compose before the next activity starts",
            loadingLabels.contains("Loading"),
        )

        // ActivityController.setup() drains the main looper. Before the infinite-animation policy
        // was installed, the spinner kept rescheduling frames and this call never returned.
        val nextActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()
        nextActivity.showContent {
            RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                RoundSyncLoadingState(label = "Second loading state")
            }
        }

        val labels =
            nextActivity.composeView
                .semanticsNodes(merged = true)
                .mapNotNull { node ->
                    if (node.config.contains(SemanticsProperties.ContentDescription)) {
                        node.config[SemanticsProperties.ContentDescription].firstOrNull()
                    } else {
                        null
                    }
                }
        assertTrue(
            "Second activity should compose while the previous loading animation remains alive",
            labels.contains("Second loading state"),
        )
    }
}
