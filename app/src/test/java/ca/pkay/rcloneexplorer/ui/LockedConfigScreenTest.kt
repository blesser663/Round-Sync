package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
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
@Config(sdk = [29])
class LockedConfigScreenTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun showScreen(
        activity: ShellHostActivity,
        darkTheme: Boolean = false,
        onUnlockClick: () -> Unit,
    ) {
        activity.showContent {
            RoundSyncHostTheme(darkTheme = darkTheme) {
                LockedConfigScreen(onUnlockClick = onUnlockClick)
            }
        }
    }

    @Test
    fun lockedConfigScreenExposesMessageHeadingUnlockActionAndDecorativeVisual() {
        val activity = launchHost()
        var unlockClicks = 0
        showScreen(activity, onUnlockClick = { unlockClicks++ })

        val message = activity.getString(R.string.configuration_is_password_protected)
        val action = activity.getString(R.string.press_to_unlock)
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val messageNode = nodes.firstOrNull { it.hasText(message) }
        assertNotNull("Locked config message missing", messageNode)
        assertTrue(
            "Locked config message should expose heading semantics",
            messageNode!!.config.contains(SemanticsProperties.Heading),
        )
        assertTrue(
            "Locked config message should rely on its text for accessibility",
            messageNode.contentDescriptions().isEmpty(),
        )

        val unlockNode = nodes.firstOrNull { it.hasText(action) }
        assertNotNull("Unlock action missing", unlockNode)
        assertEquals(Role.Button, unlockNode!!.config[SemanticsProperties.Role])
        assertTrue("Unlock action should be clickable", unlockNode.config.contains(SemanticsActions.OnClick))
        assertTrue(
            "Unlock action should rely on its visible text",
            unlockNode.contentDescriptions().isEmpty(),
        )
        assertTrue(unlockNode.click())
        assertEquals(1, unlockClicks)

        assertNotNull(
            "Locked config root should expose the screen resource tag",
            activity.composeView.findTagged(R.id.locked_config),
        )
        val unlockTagged =
            activity.composeView
                .semanticsNodes(merged = false)
                .firstOrNull { it.testTag() == LOCKED_CONFIG_UNLOCK_TAG }
        assertNotNull("Unlock action tag missing", unlockTagged)
        assertTrue(
            "Decorative lock visual should not be announced",
            activity.composeView.semanticsNodes(merged = false).all { it.contentDescriptions().isEmpty() },
        )
    }

    @Test
    fun lockedConfigScreenUsesHostThemeInDarkMode() {
        val activity = launchHost()
        var unlockClicks = 0
        showScreen(activity, darkTheme = true, onUnlockClick = { unlockClicks++ })

        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            nodes.any { it.hasText(activity.getString(R.string.configuration_is_password_protected)) },
        )
        val unlockNode = nodes.first { it.hasText(activity.getString(R.string.press_to_unlock)) }
        assertTrue(unlockNode.click())
        assertEquals(1, unlockClicks)
    }
}
