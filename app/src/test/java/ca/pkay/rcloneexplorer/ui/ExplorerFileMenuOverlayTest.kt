package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h640dp")
class ExplorerFileMenuOverlayTest {
    private val remote = RemoteItem("drive", "drive")
    private val folder =
        FileItem(
            remote,
            path = "folder",
            name = "folder",
            size = 0,
            modTime = "2026-06-01T00:00:00Z",
            mimeType = "inode/directory",
            isDir = true,
            startAtRoot = false,
        )

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(12)
    }

    private fun showOverlay(
        activity: ShellHostActivity,
        item: FileItem = folder,
        fontScale: Float = 1f,
        onEvent: (ExplorerEvent) -> Unit = {},
        onDismiss: () -> Unit = {},
    ) {
        activity.showContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(currentDensity.density, fontScale = fontScale),
            ) {
                RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                    ExplorerTheme {
                        Box(modifier = Modifier) {
                            ExplorerFileMenuOverlay(
                                request = ExplorerFileMenuRequest(item = item, token = 1L),
                                onEvent = onEvent,
                                onDismiss = onDismiss,
                            )
                        }
                    }
                }
            }
        }
        pump()
    }

    private fun scrollNode(activity: ShellHostActivity) =
        activity.composeView
            .semanticsNodes()
            .firstOrNull { it.config.contains(SemanticsActions.ScrollBy) }

    private fun panelNode(activity: ShellHostActivity) =
        activity.composeView
            .semanticsNodes(merged = true)
            .firstOrNull { it.testTag() == EXPLORER_FILE_MENU_PANEL_TAG }

    @Test
    @Config(qualifiers = "w640dp-h320dp")
    fun landscapeLargeFontMenuScrollsToReachAllActionsAndDispatchesEvents() {
        val activity = launchHost()
        var dismissed = 0
        var dispatched: ExplorerEvent? = null
        showOverlay(
            activity = activity,
            fontScale = 2f,
            onEvent = { dispatched = it },
            onDismiss = { dismissed++ },
        )

        val scrollable = scrollNode(activity)
        assertNotNull("Overlay content must expose a vertical scroll container", scrollable)
        val range = scrollable!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("All actions should overflow in landscape with large fonts", range.maxValue() > 0f)

        val scrolled = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10000f)
        assertTrue("ScrollBy should move the menu to its end", scrolled == true)
        pump()
        val scrolledRange = scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Menu should scroll to reveal trailing actions", scrolledRange.value() > 0f)

        val options = explorerFileMenuOptions(folder, remote)
        val lastOption = options.last()
        val lastNode = activity.composeView.findTagged(lastOption.id)
        assertNotNull("Last action should stay in the semantics tree", lastNode)
        assertTrue("Last action label should be exposed", lastNode!!.textValues().isNotEmpty())

        val deleteNode = activity.composeView.findTagged(R.id.action_delete)
        assertNotNull("Delete action missing", deleteNode)
        assertTrue("Delete action should be clickable", deleteNode!!.click())
        assertTrue("Delete action should merge its label for accessibility", deleteNode.hasText("Delete"))
        assertEquals(Role.Button, deleteNode.config[SemanticsProperties.Role])
        assertEquals(1, dismissed)
        assertEquals(ExplorerEvent.DeleteRequested(listOf(folder)), dispatched)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun narrowMenuFitsAvailableWidth() {
        val activity = launchHost()
        showOverlay(activity)

        val density = activity.resources.displayMetrics.density
        val panel = panelNode(activity)
        assertNotNull("Menu panel missing", panel)
        val bounds = panel!!.boundsInRoot
        assertFalse("Menu panel should have layout width", bounds.width <= 0f)
        assertTrue(
            "Menu panel should fit the narrow window",
            bounds.right <= activity.window.decorView.width + 1f && bounds.left >= -1f,
        )
        assertTrue(
            "Narrow window margin should remain adaptive",
            bounds.left >= 7f * density && bounds.right <= activity.window.decorView.width - 7f * density + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1100dp-h800dp")
    fun wideMenuCapsPanelWidth() {
        val activity = launchHost()
        showOverlay(activity)

        val density = activity.resources.displayMetrics.density
        val panel = panelNode(activity)
        assertNotNull("Menu panel missing", panel)
        val widthDp = panel!!.boundsInRoot.width / density
        assertTrue("Menu panel should have positive width", widthDp > 0f)
        assertTrue("Menu panel width ${widthDp}dp should be capped at 520dp", widthDp <= 520f + 1f)
    }

    @Test
    fun headerAndActionsExposeBlueAccessibleSemantics() {
        val activity = launchHost()
        showOverlay(activity)

        val nodes = activity.composeView.semanticsNodes(merged = true)
        val titleNode = nodes.firstOrNull { it.hasText(folder.name) }
        assertNotNull("Menu title missing", titleNode)
        assertTrue("Menu title should be a heading", titleNode!!.config.contains(SemanticsProperties.Heading))

        val propertiesNode = activity.composeView.findTagged(R.id.action_file_properties)
        assertNotNull("Properties action missing", propertiesNode)
        assertTrue(propertiesNode!!.config.contains(SemanticsActions.OnClick))
        assertTrue(
            "Action should expose visible label rather than duplicate description",
            propertiesNode.textValues().isNotEmpty() && propertiesNode.config[SemanticsProperties.Role] == Role.Button,
        )
    }
}
