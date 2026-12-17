package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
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
class RemoteListScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(
        state: RemoteListViewModel.UiState,
        events: MutableList<RemoteListEvent> = mutableListOf(),
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        RemoteListScreen(state = state, onEvent = { events += it })
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    private fun renderedDescriptions(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.contentDescriptions() }

    @Test
    fun loadingStateExposesAccessibleLabelAndHidesCatalogStates() {
        val activity = launchScreen(RemoteListViewModel.UiState(loading = true))
        val loadingLabel = context.getString(R.string.remote_list_loading)
        val texts = renderedTexts(activity)

        assertTrue(
            "Loading state should expose its accessible label",
            renderedDescriptions(activity).contains(loadingLabel),
        )
        assertFalse(
            "Loading state must not show the hidden-remotes empty state",
            texts.any { it == context.getString(R.string.remote_list_all_hidden) },
        )
        assertFalse(
            "Loading state must not show the load failure state",
            texts.any { it == context.getString(R.string.error_getting_remotes) },
        )
    }

    @Test
    fun loadErrorShowsFailureFeedbackAndRetryEvent() {
        val events = mutableListOf<RemoteListEvent>()
        val activity =
            launchScreen(
                RemoteListViewModel.UiState(
                    loading = false,
                    loadError = true,
                ),
                events,
            )
        val retryLabel = context.getString(R.string.retry_failed_sync)
        val texts = renderedTexts(activity)

        assertTrue(
            "Load failure should be visible, was $texts",
            texts.any { it == context.getString(R.string.error_getting_remotes) },
        )
        assertTrue(
            "Load failure title should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.error_getting_remotes)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )
        assertFalse(texts.any { it == context.getString(R.string.remote_list_all_hidden) })
        val retryNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(retryLabel) }
        assertTrue("Retry node should be clickable", retryNode?.click() == true)
        assertEquals(listOf<RemoteListEvent>(RemoteListEvent.RetryLoad), events)
    }

    @Test
    fun hiddenRemotesStateKeepsPolishedEmptyLayoutAndAddAction() {
        val activity =
            launchScreen(
                RemoteListViewModel.UiState(
                    loading = false,
                    configFileCreated = true,
                    allRemotes = listOf(RemoteListItem("alpha", 0, "Local Disk", "Alpha")),
                ),
            )
        val texts = renderedTexts(activity)

        assertTrue(
            "Hidden-remotes state should remain available after merge",
            texts.any { it == context.getString(R.string.remote_list_all_hidden) },
        )
        assertTrue(
            "Hidden-remotes state should expose heading semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .any {
                    it.hasText(context.getString(R.string.remote_list_all_hidden)) &&
                        it.config.contains(SemanticsProperties.Heading)
                },
        )
        assertTrue(
            "Hidden-remotes state should keep the add-remote action",
            renderedDescriptions(activity).contains(context.getString(R.string.add_remote)),
        )
    }
}
