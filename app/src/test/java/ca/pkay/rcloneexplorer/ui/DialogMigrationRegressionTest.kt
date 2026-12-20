package ca.pkay.rcloneexplorer.ui

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteDeleteError
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DialogMigrationRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        ShadowDialog.reset()
    }

    private fun pump(tasks: Int = 24) {
        flushComposeTasks(tasks)
        shadowOf(Looper.getMainLooper()).idle()
    }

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
                pump()
            }

    private fun latestDialog(): Dialog {
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Expected a dialog window", dialog)
        assertTrue("Expected the dialog to be showing", dialog.isShowing)
        return dialog
    }

    private fun dialogDecor(dialog: Dialog): View = requireNotNull(dialog.window).decorView

    private fun dialogNodes(
        dialog: Dialog,
        merged: Boolean = false,
    ): List<SemanticsNode> {
        val decor = dialogDecor(dialog)
        val ownerView =
            findSemanticsOwnerView(decor)
                ?: error("Compose semantics owner view not found in dialog")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = if (merged) owner.rootSemanticsNode else owner.unmergedRootSemanticsNode

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return flatten(root)
    }

    private fun findSemanticsOwnerView(view: View): View? =
        if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
            view
        } else if (view is ViewGroup) {
            (0 until view.childCount)
                .asSequence()
                .mapNotNull { findSemanticsOwnerView(view.getChildAt(it)) }
                .firstOrNull()
        } else {
            null
        }

    private fun relayoutForTest(view: View) {
        fun forceLayoutRecursive(current: View) {
            current.forceLayout()
            if (current is ViewGroup) {
                for (index in 0 until current.childCount) {
                    forceLayoutRecursive(current.getChildAt(index))
                }
            }
        }
        forceLayoutRecursive(view)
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

    private fun verticalScrollNode(nodes: List<SemanticsNode>): SemanticsNode =
        nodes.firstOrNull {
            it.config.contains(SemanticsActions.ScrollBy) &&
                it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        } ?: error("Expected a vertically scrollable node")

    private fun scrollToEnd(
        view: View,
        nodes: List<SemanticsNode>,
    ) {
        val scrollable = verticalScrollNode(nodes)
        val range = scrollable.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Content should overflow the compact viewport", range.maxValue() > 0f)
        val scrolled = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        assertTrue("ScrollBy should move the content", scrolled == true)
        pump(12)
        relayoutForTest(view)
    }

    private fun clickableForText(
        nodes: List<SemanticsNode>,
        text: String,
    ): SemanticsNode {
        val label =
            nodes.firstOrNull { node -> node.hasText(text) }
                ?: error("No node found with text '$text'")
        return nodes.first { node ->
            node.config.contains(SemanticsActions.OnClick) &&
                node.boundsInRoot.left <= label.boundsInRoot.left + 1f &&
                node.boundsInRoot.top <= label.boundsInRoot.top + 1f &&
                node.boundsInRoot.right >= label.boundsInRoot.right - 1f &&
                node.boundsInRoot.bottom >= label.boundsInRoot.bottom - 1f
        }
    }

    private fun assertInsideRoot(
        node: SemanticsNode,
        root: SemanticsNode,
        label: String,
    ) {
        val bounds = node.boundsInRoot
        val rootBounds = root.boundsInRoot
        assertTrue("$label should have positive width: $bounds", bounds.width > 0f)
        assertTrue("$label should have positive height: $bounds", bounds.height > 0f)
        assertTrue(
            "$label should stay inside horizontal bounds $rootBounds, was $bounds",
            bounds.left >= rootBounds.left - 1f && bounds.right <= rootBounds.right + 1f,
        )
        assertTrue(
            "$label should stay inside vertical bounds $rootBounds, was $bounds",
            bounds.top >= rootBounds.top - 1f && bounds.bottom <= rootBounds.bottom + 1f,
        )
    }

    private fun assertHeading(
        nodes: List<SemanticsNode>,
        title: String,
        root: SemanticsNode,
        label: String,
    ) {
        val heading =
            nodes.firstOrNull {
                it.hasText(title) && it.config.contains(SemanticsProperties.Heading)
            }
        assertNotNull("Expected '$label' heading '$title'", heading)
        assertInsideRoot(heading!!, root, label)
    }

    private fun generalSettingsActions(onThumbnailSizeChange: (Long) -> Unit = {}): GeneralSettingsActions =
        GeneralSettingsActions(
            onShowThumbnailsChange = {},
            onThumbnailSizeChange = onThumbnailSizeChange,
            onWifiOnlyChange = {},
            onUseProxyChange = {},
            onProxyProtocolChange = {},
            onProxyHostChange = {},
            onProxyPortChange = {},
            onProxyUsernameChange = {},
            onProxyPasswordChange = {},
            onAppShortcutsClick = {},
            onLanguageClick = {},
        )

    private fun hiddenRemotesState(remotes: List<RemoteListItem>) =
        RemoteListViewModel.UiState(
            loading = false,
            configFileCreated = true,
            remotes = remotes,
            allRemotes = remotes,
            dialog = RemoteListDialog.HiddenRemotes,
        )

    @Suppress("LongMethod")
    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun hiddenRemotesDialogWrapsLongNamesAndSelectsLastRemoteInCompactDarkWindow() {
        val longName = "Archive / family media / long provider display name"
        val lastRemote =
            RemoteListItem(
                name = "last",
                type = 0,
                typeReadable = "Local Disk",
                displayName = "Last remote",
            )
        val remotes =
            listOf(
                RemoteListItem(
                    name = "long",
                    type = 0,
                    typeReadable = "Local Disk",
                    displayName = longName,
                ),
            ) +
                (2..8).map { index ->
                    RemoteListItem(
                        name = "remote-$index",
                        type = 0,
                        typeReadable = "Local Disk",
                        displayName = "Remote $index",
                    )
                } +
                lastRemote
        val events = mutableListOf<RemoteListEvent>()
        launch(dark = true, fontScale = 2f) {
            RemoteListDialogHost(
                state = hiddenRemotesState(remotes),
                onEvent = { events += it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialRoot = initialNodes.first()
        assertHeading(
            initialNodes,
            context.getString(R.string.select_remotes_to_hide),
            initialRoot,
            "Hidden remotes dialog title",
        )

        val longNode = initialNodes.first { it.hasText(longName) }
        val shortNode = initialNodes.first { it.hasText("Remote 2") }
        assertTrue(
            "Long remote names should wrap instead of truncating",
            longNode.size.height > shortNode.size.height,
        )
        assertTrue(
            "Long remote names should stay inside the dialog width",
            longNode.boundsInRoot.width <= initialRoot.boundsInRoot.width + 1f,
        )

        scrollToEnd(decor, initialNodes)
        var nodes = dialogNodes(dialog)
        val rootAfterScroll = nodes.first()
        val lastRow = clickableForText(nodes, lastRemote.displayName)
        assertInsideRoot(lastRow, rootAfterScroll, "Last hidden remote row")
        assertTrue("Last hidden remote should be toggleable", lastRow.click())
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val select = clickableForText(nodes, context.getString(R.string.select))
        assertInsideRoot(select, nodes.first(), "Select hidden remotes action")
        assertTrue("Select hidden remotes should be clickable", select.click())
        assertEquals(
            listOf(RemoteListEvent.SetHiddenRemotes(setOf(lastRemote.name))),
            events,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun deleteDialogKeepsLongNameErrorAndActionsReachableInCompactDarkWindow() {
        val longName = "Archive / family media / long provider display name"
        val remote =
            RemoteListItem(
                name = "alpha",
                type = 0,
                typeReadable = "Local Disk",
                displayName = longName,
            )
        val errorMessage =
            "Unable to delete the remote because its configuration is still in use by several tasks"
        val events = mutableListOf<RemoteListEvent>()
        launch(dark = true, fontScale = 2f) {
            RemoteListDialogHost(
                state =
                    RemoteListViewModel.UiState(
                        loading = false,
                        configFileCreated = true,
                        remotes = listOf(remote),
                        allRemotes = listOf(remote),
                        dialog = RemoteListDialog.Delete(remote),
                        deleteError = RemoteDeleteError.Failed(remote.name, errorMessage),
                    ),
                onEvent = { events += it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialRoot = initialNodes.first()
        assertHeading(
            initialNodes,
            context.getString(R.string.delete_remote_title),
            initialRoot,
            "Delete remote dialog title",
        )
        assertTrue("Long remote name should render", initialNodes.any { it.hasText(longName) })
        assertTrue("Delete error should render", initialNodes.any { it.hasText(errorMessage) })

        scrollToEnd(decor, initialNodes)
        var nodes = dialogNodes(dialog)
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        assertInsideRoot(cancel, nodes.first(), "Cancel delete action")
        assertTrue("Cancel delete should be clickable", cancel.click())
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val delete = clickableForText(nodes, context.getString(R.string.delete))
        assertInsideRoot(delete, nodes.first(), "Confirm delete action")
        assertTrue("Confirm delete should be clickable", delete.click())
        assertEquals(
            listOf(
                RemoteListEvent.DismissDialog,
                RemoteListEvent.DeleteConfirmed(remote),
            ),
            events,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun renameDialogConfirmsEditedNameWithAdaptiveActions() {
        val remote =
            RemoteListItem(
                name = "alpha",
                type = 0,
                typeReadable = "Local Disk",
                displayName = "Alpha Remote",
            )
        val events = mutableListOf<RemoteListEvent>()
        launch(dark = true, fontScale = 2f) {
            RemoteListDialogHost(
                state =
                    RemoteListViewModel.UiState(
                        loading = false,
                        configFileCreated = true,
                        remotes = listOf(remote),
                        allRemotes = listOf(remote),
                        dialog = RemoteListDialog.Rename(remote),
                    ),
                onEvent = { events += it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        var nodes = dialogNodes(dialog)
        assertHeading(
            nodes,
            context.getString(R.string.rename_remote),
            nodes.first(),
            "Rename remote dialog title",
        )
        val field = nodes.first { it.config.contains(SemanticsProperties.EditableText) }
        val setText = checkNotNull(field.config[SemanticsActions.SetText].action)
        assertTrue(setText.invoke(AnnotatedString("New display name")))
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val select = clickableForText(nodes, context.getString(R.string.select))
        assertInsideRoot(select, nodes.first(), "Rename confirm action")
        assertTrue("Rename confirm should be clickable", select.click())
        assertEquals(
            listOf(RemoteListEvent.RenameConfirmed(remote, "New display name")),
            events,
        )
    }

    @Suppress("LongMethod")
    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun thumbnailSizeDialogValidatesErrorAndConfirmsInCompactDarkWindow() {
        var confirmedSize = -1L
        val title = context.getString(R.string.pref_thumbnails_size_title)
        val activity =
            launch(dark = true, fontScale = 2f) {
                GeneralSettingsScreen(
                    snapshot =
                        SettingsSnapshot(
                            showThumbnails = true,
                            thumbnailSizeLimit = 20L * 1024L * 1024L,
                        ),
                    languageLabel = "English",
                    protocolOptions = listOf("HTTP", "SOCKS5"),
                    actions = generalSettingsActions { confirmedSize = it },
                )
            }
        val thumbnailRow =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.hasText(title) && it.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Thumbnail size settings row should be clickable", thumbnailRow)
        assertTrue("Settings row should open the thumbnail dialog", thumbnailRow!!.click())
        pump()

        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        var nodes = dialogNodes(dialog)
        val root = nodes.first()
        assertHeading(nodes, title, root, "Thumbnail size dialog title")
        val selectedMbChip =
            dialogNodes(dialog, merged = true)
                .first {
                    it.hasText("MB") && it.config.contains(SemanticsActions.OnClick)
                }
        assertEquals(Role.Button, selectedMbChip.config[SemanticsProperties.Role])
        assertTrue(
            "Stored size should start in MB",
            selectedMbChip.config.contains(SemanticsProperties.Selected) &&
                selectedMbChip.config[SemanticsProperties.Selected],
        )
        val kbChip =
            dialogNodes(dialog, merged = true)
                .first {
                    it.hasText("KB") && it.config.contains(SemanticsActions.OnClick)
                }
        assertTrue("KB chip should be clickable", kbChip.click())
        pump(8)
        relayoutForTest(decor)
        val selectedKbChip =
            dialogNodes(dialog, merged = true)
                .first {
                    it.hasText("KB") && it.config.contains(SemanticsActions.OnClick)
                }
        assertTrue(
            "Selected KB unit should be exposed to accessibility services",
            selectedKbChip.config.contains(SemanticsProperties.Selected) &&
                selectedKbChip.config[SemanticsProperties.Selected],
        )
        val mbChipAfterKb =
            dialogNodes(dialog, merged = true)
                .first {
                    it.hasText("MB") && it.config.contains(SemanticsActions.OnClick)
                }
        assertTrue("MB chip should be clickable", mbChipAfterKb.click())
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)

        val field = nodes.first { it.config.contains(SemanticsProperties.EditableText) }
        val setText = checkNotNull(field.config[SemanticsActions.SetText].action)
        assertTrue(setText.invoke(AnnotatedString("not-a-number")))
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        scrollToEnd(decor, nodes)
        nodes = dialogNodes(dialog)
        val select = clickableForText(nodes, context.getString(R.string.select))
        assertInsideRoot(select, nodes.first(), "Thumbnail confirm action")
        assertTrue("Thumbnail confirm should be clickable", select.click())
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val invalidMessage = context.getString(R.string.agent3_thumbnail_size_invalid)
        val errorNode = nodes.firstOrNull { it.hasText(invalidMessage) }
        assertNotNull("Invalid size should show a supporting error", errorNode)
        assertTrue(
            "Invalid size error should expose error semantics",
            errorNode!!.config.contains(SemanticsProperties.Error),
        )
        assertEquals(-1L, confirmedSize)

        val fieldAfterError = nodes.first { it.config.contains(SemanticsProperties.EditableText) }
        val setValidText =
            checkNotNull(fieldAfterError.config[SemanticsActions.SetText].action)
        assertTrue(setValidText.invoke(AnnotatedString("5")))
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val selectAfterFix = clickableForText(nodes, context.getString(R.string.select))
        assertInsideRoot(selectAfterFix, nodes.first(), "Thumbnail confirm action after fix")
        assertTrue("Thumbnail confirm should be clickable after fix", selectAfterFix.click())
        pump(8)
        assertEquals(5L * 1024L * 1024L, confirmedSize)
    }
}
