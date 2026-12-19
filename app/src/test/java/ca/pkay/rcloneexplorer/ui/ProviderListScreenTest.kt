package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListUiState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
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
class ProviderListScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchScreen(state: ProviderListUiState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        ProviderListScreen(
                            state = state,
                            onProviderSelected = {},
                            onNext = {},
                        )
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    private fun renderedContentDescriptions(activity: ShellHostActivity): List<String> =
        activity.composeView
            .semanticsNodes(merged = true)
            .flatMap {
                if (it.config.contains(SemanticsProperties.ContentDescription)) {
                    it.config[SemanticsProperties.ContentDescription]
                } else {
                    emptyList()
                }
            }

    @Test
    fun loadingStateDoesNotRenderEmptyProviderMessage() {
        val activity = launchScreen(ProviderListUiState(isLoading = true))
        val texts = renderedTexts(activity)
        val descriptions = renderedContentDescriptions(activity)
        val loading = context.getString(R.string.loading)
        val empty = context.getString(R.string.provider_list_empty)

        assertTrue("Loading state should be rendered, was $texts", texts.any { it == loading })
        assertTrue(
            "Loading state should expose a loading description, was $descriptions",
            descriptions.any { it == loading },
        )
        assertFalse("Loading must not flash the empty state, was $texts", texts.any { it == empty })
    }

    @Test
    fun completedEmptyLoadRendersEmptyProviderMessage() {
        val activity = launchScreen(ProviderListUiState(isLoading = false))
        val texts = renderedTexts(activity)

        assertTrue(
            "Completed empty load should render the empty state, was $texts",
            texts.any { it == context.getString(R.string.provider_list_empty) },
        )
        assertFalse(texts.any { it == context.getString(R.string.loading) })
    }

    @Test
    fun completedLoadRendersProviders() {
        val provider = Provider("webdav").apply { description = "WebDAV" }
        val activity =
            launchScreen(
                ProviderListUiState(
                    providers = listOf(provider),
                    isLoading = false,
                ),
            )
        val texts = renderedTexts(activity)

        assertTrue("Loaded provider should be rendered, was $texts", texts.any { it == "Webdav" })
        assertFalse(
            "Loaded provider list must not show the empty state, was $texts",
            texts.any { it == context.getString(R.string.provider_list_empty) },
        )
    }
}
