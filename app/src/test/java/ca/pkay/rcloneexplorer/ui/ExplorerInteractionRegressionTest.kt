package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.resourceTag
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.testTag
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExplorerInteractionRegressionTest {
    private val remote = RemoteItem("drive", "drive")

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun item(
        name: String,
        isDir: Boolean = false,
        size: Long = if (isDir) 0L else 10L,
    ) = FileItem(
        remote = remote,
        path = name,
        name = name,
        size = size,
        modTime = "2026-06-01T00:00:00Z",
        mimeType = if (isDir) "inode/directory" else "text/plain",
        isDir = isDir,
        startAtRoot = false,
    )

    private fun driveState(
        items: List<FileItem>,
        selectedItems: List<FileItem> = emptyList(),
    ) = ExplorerUiState(
        initialized = true,
        currentPath = "//drive",
        items = items,
        selectedItems = selectedItems,
    )

    private fun launch(
        dark: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    val currentDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(currentDensity.density, fontScale = fontScale),
                    ) {
                        RoundSyncTheme(darkTheme = dark, dynamicColor = false) {
                            content()
                        }
                    }
                }
                settle(activity)
            }

    private fun settle(activity: ShellHostActivity) {
        repeat(2) {
            flushComposeTasks(24)
            shadowOf(Looper.getMainLooper()).idle()
            relayout(activity.composeView)
        }
        flushComposeTasks(12)
    }

    private fun relayout(view: View) {
        fun forceLayout(current: View) {
            current.forceLayout()
            if (current is ViewGroup) {
                for (index in 0 until current.childCount) {
                    forceLayout(current.getChildAt(index))
                }
            }
        }
        forceLayout(view)
        val width = view.measuredWidth
        val height = view.measuredHeight
        if (width > 0 && height > 0) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            view.layout(view.left, view.top, view.left + width, view.top + height)
        }
    }

    private fun scrollNode(activity: ShellHostActivity): SemanticsNode? =
        activity.composeView.semanticsNodes().firstOrNull {
            it.config.contains(SemanticsActions.ScrollBy) &&
                it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        }

    private fun fileMenuPanel(activity: ShellHostActivity): SemanticsNode? =
        activity.composeView
            .semanticsNodes()
            .firstOrNull { it.testTag() == EXPLORER_FILE_MENU_PANEL_TAG }

    private fun descriptions(activity: ShellHostActivity): List<String> =
        activity.composeView
            .semanticsNodes(merged = true)
            .filter { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }
            .flatMap { it.contentDescriptions() }

    private fun assertInsideRoot(
        node: SemanticsNode,
        root: SemanticsNode,
        label: String,
    ) {
        val bounds = node.boundsInRoot
        val rootBounds = root.boundsInRoot
        assertTrue("$label should have positive size: $bounds", bounds.width > 0f && bounds.height > 0f)
        assertTrue(
            "$label should stay within root $rootBounds, was $bounds",
            bounds.left >= rootBounds.left - 1f &&
                bounds.top >= rootBounds.top - 1f &&
                bounds.right <= rootBounds.right + 1f &&
                bounds.bottom <= rootBounds.bottom + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-night")
    fun longNamesKeepRowsAndOptionsReachableInCompactDarkLargeFont() {
        val longDirName =
            "Quarterly archive / northern region / holiday photos " +
                "and shared family albums (keep this directory)"
        val longFileName =
            "Annual financial report with an intentionally long name " +
                "that must remain readable at large fonts.pdf"
        val directory = item(longDirName, isDir = true)
        val file = item(longFileName)
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(dark = true, fontScale = 2f) {
                ExplorerScreen(
                    state = driveState(listOf(directory, file)),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val root = activity.composeView.semanticsNodes().first()
        val merged = activity.composeView.semanticsNodes(merged = true)
        val fileRow =
            merged.firstOrNull { node ->
                node.contentDescriptions().any { it.startsWith(longFileName) }
            }
        assertNotNull("Long file row should expose its content description", fileRow)
        val fileRowNode = fileRow!!
        assertTrue(
            "Row semantics should keep the complete long filename",
            fileRowNode.contentDescriptions().any { it.contains(longFileName) } ||
                fileRowNode.textValues().contains(longFileName),
        )
        assertInsideRoot(fileRowNode, root, "Long file row")
        val dirRow =
            merged.firstOrNull { node ->
                node.contentDescriptions().any { it.startsWith(longDirName) }
            }
        assertNotNull("Long directory row should expose its content description", dirRow)
        assertInsideRoot(dirRow!!, root, "Long directory row")
        val optionNodes =
            activity.composeView.semanticsNodes(merged = false).filter { node ->
                node.testTag() == activity.composeView.resourceTag(R.id.file_options) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertEquals("Each row should keep its options control", 2, optionNodes.size)
        optionNodes.forEach { assertInsideRoot(it, root, "Row options control") }
        val fileOptions =
            optionNodes.firstOrNull { node ->
                node.boundsInRoot.top >= fileRowNode.boundsInRoot.top - 1f &&
                    node.boundsInRoot.bottom <= fileRowNode.boundsInRoot.bottom + 1f
            }
        assertNotNull("File row options control should be reachable", fileOptions)
        assertTrue(fileOptions!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.ItemOptionsClicked(file)), events)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-night")
    fun selectionModeRowExposesSelectedStateAndActionsStayReachable() {
        val selectedName =
            "Selected folder with a deliberately long name that must stay readable " +
                "in compact dark mode with large fonts"
        val selected = item(selectedName, isDir = true)
        val other = item("Other folder in the same listing", isDir = true)
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch(dark = true, fontScale = 2f) {
                ExplorerScreen(
                    state = driveState(listOf(selected, other), selectedItems = listOf(selected)),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val root = activity.composeView.semanticsNodes().first()
        val rows = activity.composeView.semanticsNodes(merged = true)
        val selectedRow =
            rows.firstOrNull { node ->
                node.contentDescriptions().any { it.startsWith(selectedName) }
            } ?: error("Selected long-named row missing")
        assertTrue(selectedRow.config.contains(SemanticsProperties.Selected))
        assertTrue(selectedRow.config[SemanticsProperties.Selected])
        assertInsideRoot(selectedRow, root, "Selected row")
        val otherRow =
            rows.firstOrNull { node ->
                node.contentDescriptions().any { it.startsWith(other.name) }
            } ?: error("Unselected row missing")
        assertTrue(otherRow.config.contains(SemanticsProperties.Selected))
        assertFalse(otherRow.config[SemanticsProperties.Selected])
        assertTrue(rows.any { it.hasText("1 selected") })
        val actionIds = listOf(R.id.file_download, R.id.file_move, R.id.file_rename, R.id.file_delete)
        actionIds.forEach { id ->
            val action = activity.composeView.findTagged(id)
            assertNotNull("Selection action $id missing", action)
            val actionNode = action!!
            assertInsideRoot(actionNode, root, "Selection action $id")
            assertTrue(actionNode.click())
        }
        val clear = rows.firstOrNull { it.hasText(activity.getString(R.string.explorer_clear_action)) }
        assertNotNull("Clear selection action missing", clear)
        val clearNode = clear!!
        assertInsideRoot(clearNode, root, "Clear selection")
        assertTrue(clearNode.click())
        assertEquals(
            listOf(
                ExplorerEvent.DownloadSelected,
                ExplorerEvent.MoveSelected,
                ExplorerEvent.RenameSelected,
                ExplorerEvent.DeleteSelected,
                ExplorerEvent.CancelSelection,
            ),
            events,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-night")
    fun rowOptionsRequestOpensOverlayAndActionClickDispatchesAndDismisses() {
        val longName =
            "A long report file name that should stay safe inside the menu title " +
                "while the overlay is shown on a compact screen.pdf"
        val file = item(longName)
        val events = mutableListOf<ExplorerEvent>()
        var request by mutableStateOf<ExplorerFileMenuRequest?>(null)
        var dismissals = 0
        val activity =
            launch(dark = true, fontScale = 2f) {
                ExplorerScreen(
                    state = driveState(listOf(file)),
                    onEvent = { event ->
                        events += event
                        if (event is ExplorerEvent.ItemOptionsClicked) {
                            request = ExplorerFileMenuRequest(event.item, token = 1L)
                        }
                    },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                    fileMenuRequest = request,
                    onDismissFileMenu = {
                        request = null
                        dismissals += 1
                    },
                )
            }
        val root = activity.composeView.semanticsNodes().first()
        val options =
            activity.composeView.findTagged(R.id.file_options) ?: error("Options control missing")
        assertTrue(options.click())
        settle(activity)
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.ItemOptionsClicked(file)), events)
        val menuPanel =
            fileMenuPanel(activity) ?: error("Options request should open the menu overlay")
        assertInsideRoot(menuPanel, root, "File menu panel")
        val titleNode =
            activity.composeView.semanticsNodes().firstOrNull {
                it.hasText(longName) && it.config.contains(SemanticsProperties.Heading)
            } ?: error("Menu title should expose the full long filename")
        assertInsideRoot(titleNode, root, "File menu title")
        assertTrue(
            "Long filename title should stay bounded inside the compact panel",
            titleNode.boundsInRoot.height < menuPanel.boundsInRoot.height / 2f,
        )
        val actionNode =
            activity.composeView.findTagged(R.id.action_file_properties)
                ?: error("Properties action missing")
        assertInsideRoot(actionNode, root, "Properties action")
        assertTrue(actionNode.click())
        settle(activity)
        assertNull("Action click should dismiss the menu", fileMenuPanel(activity))
        assertEquals(
            listOf(ExplorerEvent.ItemOptionsClicked(file), ExplorerEvent.PropertiesRequested(file)),
            events,
        )
        assertEquals(1, dismissals)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-night")
    fun compactOverlayIsBottomAnchoredAndScrimCancelDismisses() {
        val longName =
            "Another very long menu title that wraps or ellipsizes without escaping " +
                "the compact bottom anchored panel.pdf"
        val file = item(longName)
        val events = mutableListOf<ExplorerEvent>()
        var request by mutableStateOf<ExplorerFileMenuRequest?>(
            ExplorerFileMenuRequest(item = file, token = 1L),
        )
        var dismissals = 0
        val activity =
            launch(dark = true, fontScale = 2f) {
                ExplorerScreen(
                    state = driveState(listOf(file)),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                    fileMenuRequest = request,
                    onDismissFileMenu = {
                        request = null
                        dismissals += 1
                    },
                )
            }
        val root = activity.composeView.semanticsNodes().first()
        val density = activity.resources.displayMetrics.density
        val panel = fileMenuPanel(activity)
        assertNotNull("Menu overlay missing", panel)
        val menuPanel = panel!!
        assertInsideRoot(menuPanel, root, "File menu panel")
        assertTrue(
            "Menu panel should stay bottom-anchored in the compact viewport",
            menuPanel.boundsInRoot.bottom > root.boundsInRoot.bottom - 48f * density,
        )
        assertTrue(
            "Window bounds should contain the menu panel",
            menuPanel.boundsInRoot.right <= activity.window.decorView.width + 1f &&
                menuPanel.boundsInRoot.bottom <= activity.window.decorView.height + 1f,
        )
        val cancelLabel = activity.getString(R.string.cancel)
        val scrim =
            activity.composeView.semanticsNodes(merged = false).firstOrNull {
                it.config.contains(SemanticsActions.OnClick) &&
                    it.config[SemanticsActions.OnClick].label == cancelLabel
            }
        assertNotNull("Overlay scrim should expose cancel semantics", scrim)
        assertTrue(scrim!!.click())
        settle(activity)
        assertNull("Scrim cancel should remove the menu", fileMenuPanel(activity))
        assertEquals(1, dismissals)
        assertTrue("Scrim cancel should not dispatch menu actions", events.isEmpty())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun refreshKeepsScrollPositionForSameAndBumpedScrollToken() {
        val names = (0 until 60).map { "file-%02d.txt".format(it) }
        var state by mutableStateOf(driveState(names.map { item(it) }))
        val activity =
            launch {
                ExplorerScreen(
                    state = state,
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val listBefore = scrollNode(activity)
        assertNotNull("Explorer list should expose scroll semantics", listBefore)
        val moved = listBefore!!.config[SemanticsActions.ScrollBy].action?.invoke(0f, 900f)
        assertTrue("List should scroll on a compact viewport", moved == true)
        settle(activity)
        val beforeRange = scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("List should move past the top", beforeRange.value() > 0f)
        val anchor =
            descriptions(activity)
                .first { desc -> names.any { desc.startsWith(it) } }
                .substringBefore(", ")
        state = state.copy(items = names.map { item(it, size = 11L) })
        settle(activity)
        assertTrue(
            "Same-token refresh should retain the scrolled position",
            scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f,
        )
        assertTrue(
            "Previously visible row $anchor should remain visible after same-token refresh",
            descriptions(activity).any { it.startsWith(anchor) },
        )
        state =
            state.copy(
                items = names.map { item(it, size = 12L) },
                scrollToken = state.scrollToken + 1,
            )
        settle(activity)
        assertTrue(
            "Bumped-token refresh should retain the scrolled position",
            scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f,
        )
        assertTrue(
            "Previously visible row $anchor should remain visible after bumped-token refresh",
            descriptions(activity).any { it.startsWith(anchor) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun navigationRestoresRequestedScrollPositionOnNewPath() {
        val nestedItems = (0 until 50).map { item("nested-%02d.txt".format(it)) }
        var state by mutableStateOf(
            driveState((0 until 50).map { item("root-%02d.txt".format(it)) }),
        )
        val activity =
            launch {
                ExplorerScreen(
                    state = state,
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        state =
            state.copy(
                currentPath = "folder",
                items = nestedItems,
                scrollPosition = 25,
                scrollOffset = 10,
                scrollToken = state.scrollToken + 1,
            )
        settle(activity)
        val restored = descriptions(activity)
        assertTrue(
            "Restored path should show the requested item",
            restored.any { it.startsWith(nestedItems[25].name) },
        )
        assertTrue(
            "Restored path should not jump to the first item",
            restored.none { it.startsWith(nestedItems[0].name) },
        )
        val range = scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Restored list should report a positive scroll range", range.value() > 0f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun staleScrollFromPreviousPathDoesNotLeakIntoNewPath() {
        val rootItems = (0 until 50).map { item("root-%02d.txt".format(it)) }
        val freshItems = (0 until 50).map { item("fresh-%02d.txt".format(it)) }
        var state by mutableStateOf(
            ExplorerUiState(
                initialized = true,
                currentPath = "//drive",
                items = rootItems,
                scrollPosition = 20,
                scrollOffset = 10,
                scrollToken = 1,
            ),
        )
        val activity =
            launch {
                ExplorerScreen(
                    state = state,
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertTrue(
            "Initial restored path should show the requested item",
            descriptions(activity).any { it.startsWith(rootItems[20].name) },
        )
        state = state.copy(currentPath = "fresh", items = freshItems)
        settle(activity)
        val fresh = descriptions(activity)
        assertTrue(
            "New path should start at the first item",
            fresh.any { it.startsWith(freshItems[0].name) },
        )
        assertTrue(
            "Stale restored position should not scroll the new path",
            fresh.none { it.startsWith(freshItems[20].name) },
        )
        assertEquals(
            0f,
            scrollNode(activity)!!.config[SemanticsProperties.VerticalScrollAxisRange].value(),
            0.01f,
        )
    }
}
