package ca.pkay.rcloneexplorer.ui

import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigFormState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.rclone.ProviderOption
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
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
class DynamicRemoteConfigScreenTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun formState(
        showAdvanced: Boolean,
        query: String,
    ): RemoteConfigFormState =
        RemoteConfigFormState(
            providerTitle = "webdav",
            options =
                listOf(
                    ProviderOption().apply {
                        name = "advanced_opt"
                        help = "advanced_opt help"
                        type = "string"
                        advanced = true
                    },
                ),
            values = emptyMap(),
            remoteName = "",
            isEdit = false,
            nameLocked = false,
            useOauth = false,
            showAdvanced = showAdvanced,
            query = query,
        )

    private fun launchScreen(
        state: RemoteConfigFormState,
        events: MutableList<RemoteConfigFormEvent>,
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false) {
                        DynamicRemoteConfigScreen(
                            state = state,
                            onEvent = { events += it },
                        )
                    }
                }
                flushComposeTasks(24)
            }

    private fun renderedTexts(activity: ShellHostActivity): List<String> =
        activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

    @Test
    fun hiddenAdvancedOnlySearchResultKeepsAdvancedToggleReachable() {
        val events = mutableListOf<RemoteConfigFormEvent>()
        val activity = launchScreen(formState(showAdvanced = false, query = "advanced_opt"), events)
        val texts = renderedTexts(activity)
        val toggleLabel = context.getString(R.string.toggle_advanced_options)

        assertTrue(
            "Empty search state should be rendered, was $texts",
            texts.any { it == context.getString(R.string.dynamic_config_no_matching_options) },
        )
        val toggleNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.hasText(toggleLabel) &&
                        it.config.contains(SemanticsProperties.Role) &&
                        it.config[SemanticsProperties.Role] == Role.Switch
                }
        assertNotNull("Advanced options toggle should remain reachable, was $texts", toggleNode)
        assertTrue("Advanced options toggle should be clickable", toggleNode!!.click())
        assertEquals(listOf<RemoteConfigFormEvent>(RemoteConfigFormEvent.ToggleAdvancedOptions), events)
    }

    @Test
    fun enabledAdvancedOptionsRevealMatchingOption() {
        val events = mutableListOf<RemoteConfigFormEvent>()
        val activity = launchScreen(formState(showAdvanced = true, query = "advanced_opt"), events)
        val texts = renderedTexts(activity)

        assertTrue(
            "Matching advanced option should be rendered, was $texts",
            texts.any { it == "Advanced Opt" },
        )
        assertFalse(
            "Empty search state should be replaced once the advanced option is visible",
            texts.any { it == context.getString(R.string.dynamic_config_no_matching_options) },
        )
        assertTrue(events.isEmpty())
    }
}
