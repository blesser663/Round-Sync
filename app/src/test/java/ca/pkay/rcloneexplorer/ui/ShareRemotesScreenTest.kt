package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ShareRemotesScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(
        state: RemoteListViewModel.UiState,
        onRetry: () -> Unit = {},
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        ShareRemotesScreen(
                            state = state,
                            onRemoteClick = {},
                            onRetry = onRetry,
                        )
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    @Test
    fun loadingStateDoesNotShowEmptyOrErrorMessages() {
        val activity =
            launchScreen(
                RemoteListViewModel.UiState(
                    loading = true,
                    loadError = false,
                ),
            )
        val texts = renderedTexts(activity)

        assertFalse(texts.any { it == context.getString(R.string.share_no_remotes) })
        assertFalse(texts.any { it == context.getString(R.string.error_getting_remotes) })
    }

    @Test
    fun loadErrorShowsFailureFeedbackAndRetryButton() {
        var retries = 0
        val activity =
            launchScreen(
                RemoteListViewModel.UiState(
                    loading = false,
                    loadError = true,
                ),
            ) { retries += 1 }
        val retryLabel = context.getString(R.string.retry_failed_sync)
        val texts = renderedTexts(activity)

        assertTrue(
            "Load failure should be visible, was $texts",
            texts.any { it == context.getString(R.string.error_getting_remotes) },
        )
        assertTrue(
            "Retry action should be visible, was $texts",
            texts.any { it == retryLabel },
        )
        assertFalse(texts.any { it == context.getString(R.string.share_no_remotes) })
        assertTrue(
            "Load failure title should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.error_getting_remotes)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )

        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }
        assertTrue("Retry node should be clickable", retryNode?.click() == true)
        assertEquals(1, retries)
    }

    @Test
    fun emptyCatalogShowsNoRemotesMessageInsteadOfFailure() {
        val activity = launchScreen(RemoteListViewModel.UiState(loading = false))
        val texts = renderedTexts(activity)

        assertTrue(
            "Empty catalog should show no-remotes message, was $texts",
            texts.any { it == context.getString(R.string.share_no_remotes) },
        )
        assertTrue(
            "Empty catalog message should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.share_no_remotes)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )
        assertFalse(texts.any { it == context.getString(R.string.error_getting_remotes) })
    }
}
