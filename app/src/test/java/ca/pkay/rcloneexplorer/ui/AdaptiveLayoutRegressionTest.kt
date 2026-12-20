package ca.pkay.rcloneexplorer.ui

import android.app.Dialog
import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.TriggerViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncDialogButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerListingError
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import ca.pkay.rcloneexplorer.preferences.setTheme
import ca.pkay.rcloneexplorer.shell.MainShellDrawer
import ca.pkay.rcloneexplorer.shell.ShellDrawerRemoteItem
import ca.pkay.rcloneexplorer.shell.ShellDrawerUiState
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.SyncLog
import kotlinx.coroutines.runBlocking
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

@Suppress("LargeClass")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveLayoutRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        Settings.System.putString(
            context.contentResolver,
            Settings.System.TIME_12_24,
            "12",
        )
    }

    @After
    fun tearDown() {
        ShadowDialog.reset()
        runBlocking {
            SettingsStore(context).setTheme(ActivityHelper.FOLLOW_SYSTEM.toString())
        }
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

    private fun dialogNodes(dialog: Dialog): List<SemanticsNode> {
        val decor = dialogDecor(dialog)
        val ownerView =
            findSemanticsOwnerView(decor)
                ?: error("Compose semantics owner view not found in dialog")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = owner.unmergedRootSemanticsNode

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

    private fun scrollUntilVisibleBySmallSteps(
        activity: ShellHostActivity,
        label: String,
        maxSteps: Int = 120,
    ): SemanticsNode {
        var steps = 0
        while (steps < maxSteps) {
            steps += 1
            relayoutForTest(activity.composeView)
            val target =
                activity.composeView
                    .semanticsNodes(merged = true)
                    .firstOrNull {
                        it.hasText(label) &&
                            it.boundsInRoot.width > 0f &&
                            it.boundsInRoot.height > 0f
                    }
            if (target != null) {
                return target
            }
            val scrollable = verticalScrollNode(activity.composeView.semanticsNodes(merged = false))
            val moved = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 8f)
            if (moved != true) {
                break
            }
            pump(4)
        }
        return activity.composeView
            .semanticsNodes(merged = true)
            .firstOrNull {
                it.hasText(label) &&
                    it.boundsInRoot.width > 0f &&
                    it.boundsInRoot.height > 0f
            }
            ?: error("Node '$label' never became visible while scrolling")
    }

    private fun scrollUntilVisible(
        activity: ShellHostActivity,
        maxSteps: Int = 40,
        predicate: (SemanticsNode) -> Boolean,
    ): SemanticsNode {
        var steps = 0
        while (steps < maxSteps) {
            steps += 1
            relayoutForTest(activity.composeView)
            val nodes = activity.composeView.semanticsNodes(merged = false)
            val scrollable = verticalScrollNode(nodes)
            val viewport = scrollable.boundsInRoot
            val target =
                nodes.firstOrNull { node ->
                    predicate(node) &&
                        node.boundsInRoot.height > 0f &&
                        node.boundsInRoot.top >= viewport.top - 1f &&
                        node.boundsInRoot.bottom <= viewport.bottom + 1f
                }
            if (target != null) {
                return target
            }
            val moved = scrollable.config[SemanticsActions.ScrollBy].action?.invoke(0f, 120f)
            if (moved != true) {
                break
            }
            pump(4)
        }
        relayoutForTest(activity.composeView)
        val finalNodes = activity.composeView.semanticsNodes(merged = false)
        return finalNodes.firstOrNull(predicate)
            ?: error("Target node never became visible while scrolling")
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

    private fun assertInsideActivityRoot(
        activity: ShellHostActivity,
        node: SemanticsNode,
        label: String,
    ) {
        assertInsideRoot(node, activity.composeView.semanticsNodes().first(), label)
    }

    private fun taskCallbacks(
        onDeleteFilter: (Filter) -> Unit = {},
        onSave: () -> Unit = {},
    ) = TaskEditorCallbacks(
        onTitleChange = {},
        onRemoteSelected = {},
        onRemotePathClick = {},
        onLocalPathClick = {},
        onDirectionSelected = {},
        onMd5sumChange = {},
        onWifiOnlyChange = {},
        onDeleteExcludedChange = {},
        onFilterSelected = {},
        onCreateFilter = {},
        onEditFilter = {},
        onDeleteFilter = onDeleteFilter,
        onFailFollowupSelected = {},
        onSuccessFollowupSelected = {},
        onReload = {},
        onSave = onSave,
    )

    private fun triggerCallbacks(onSave: () -> Unit = {}) =
        TriggerEditorCallbacks(
            onTitleChange = {},
            onEnabledChange = {},
            onTypeSelected = {},
            onIntervalSelected = {},
            onTimeChange = { _, _ -> },
            onWeekdayChange = { _, _ -> },
            onTargetTaskSelected = {},
            onSave = onSave,
        )

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun drawerWrapsPinnedNamesAndKeepsFooterReachableAtLargeFont() {
        val title = "Family archive / northern region / holiday photos"
        val state =
            ShellDrawerUiState(
                selectedItemId = 2,
                pinnedRemotes = listOf(ShellDrawerRemoteItem(2, title, R.drawable.ic_twotone_cloud_24)),
            )
        var footer = 0
        val activity =
            launch(dark = true, fontScale = 2f) {
                MainShellDrawer(state, onDestinationSelected = {}, onFooterSelected = { footer = it })
            }
        val view = activity.composeView
        val before = view.semanticsNodes(merged = false)
        val label = before.first { it.hasText(title) }
        val reference = before.first { it.hasText(activity.getString(R.string.tasks)) }
        assertTrue("Pinned name should wrap to multiple lines", label.size.height > reference.size.height)
        scrollToEnd(view, before)
        val nodes = view.semanticsNodes(merged = true)
        val about = nodes.first { it.hasText(activity.getString(R.string.about)) }
        assertInsideRoot(about, nodes.first(), "Drawer footer")
        assertTrue(about.click())
        assertEquals(R.id.navAbout, footer)
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp")
    fun sortSelectionDialogScrollsAllOptionsAndConfirmsInDarkLargeFont() {
        var selected: Pair<SortField, Boolean>? = null
        launch(dark = true, fontScale = 2f) {
            SortSelectionDialog(
                sortOrder = 0,
                onDismiss = {},
                onSelect = { field, ascending -> selected = field to ascending },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialRoot = initialNodes.first()
        val titleNode = initialNodes.first { it.hasText(context.getString(R.string.sort)) }
        assertInsideRoot(titleNode, initialRoot, "Sort dialog title")
        scrollToEnd(decor, initialNodes)
        var nodes = dialogNodes(dialog)
        val root = nodes.first()
        val descending = clickableForText(nodes, context.getString(R.string.sort_descending))
        assertInsideRoot(descending, root, "Descending option")
        assertTrue(descending.click())
        pump()
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val ok = clickableForText(nodes, context.getString(R.string.ok))
        assertInsideRoot(ok, root, "OK action")
        assertTrue(ok.click())
        assertEquals(SortField.NAME to false, selected)
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun newFolderDialogScrollsBodyAndKeepsActionsReachableAtLargeFont() {
        var confirmed: String? = null
        var dismissed = 0
        launch(fontScale = 2f) {
            NewFolderDialog(
                onDismiss = { dismissed += 1 },
                onConfirm = { confirmed = it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        var nodes = dialogNodes(dialog)
        val field = nodes.first { it.config.contains(SemanticsProperties.EditableText) }
        val setText = checkNotNull(field.config[SemanticsActions.SetText].action)
        assertTrue(setText.invoke(AnnotatedString("Quarterly Reports")))
        pump()
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val titleNode = nodes.first { it.hasText(context.getString(R.string.create_new_folder)) }
        scrollToEnd(decor, nodes)
        nodes = dialogNodes(dialog)
        val root = nodes.first()
        assertInsideRoot(titleNode, root, "New folder dialog title")
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        val okay = clickableForText(nodes, context.getString(R.string.okay_confirmation))
        assertInsideRoot(cancel, root, "Cancel action")
        assertInsideRoot(okay, root, "Okay action")
        assertTrue(cancel.click())
        assertTrue(okay.click())
        assertEquals(1, dismissed)
        assertEquals("Quarterly Reports", confirmed)
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp")
    fun storageDialogScrollsLongRootListAndSelectsLastRoot() {
        val roots = (1..12).map { "/storage/volume-$it" }
        var selected: String? = null
        launch(fontScale = 2f) {
            StorageDialog(
                state =
                    FilePickerState(
                        rootPath = roots.first(),
                        currentPath = roots.first(),
                        storageRoots = roots,
                    ),
                onDismiss = {},
                onSelect = { selected = it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        scrollToEnd(decor, dialogNodes(dialog))
        var nodes = dialogNodes(dialog)
        val root = nodes.first()
        val lastRoot = clickableForText(nodes, roots.last())
        assertInsideRoot(lastRoot, root, "Last storage root")
        assertTrue(lastRoot.click())
        pump(8)
        relayoutForTest(decor)
        nodes = dialogNodes(dialog)
        val select = clickableForText(nodes, context.getString(R.string.select))
        assertInsideRoot(select, root, "Select action")
        assertTrue(select.click())
        assertEquals(roots.last(), selected)
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun deleteFilterDialogKeepsScrollableMessageAndActionsReachable() {
        val longTitle = List(20) { "filter-$it" }.joinToString(" ")
        var deleted = 0
        var dismissed = 0
        launch(dark = true, fontScale = 2f) {
            DeleteFilterConfirmationDialog(
                filter = Filter(1).apply { title = longTitle },
                onDelete = { deleted += 1 },
                onDismiss = { dismissed += 1 },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val initialNodes = dialogNodes(dialog)
        val initialRoot = initialNodes.first()
        val titleNode =
            initialNodes.first { it.hasText(context.getString(R.string.agent3_task_edit_filter_delete_title)) }
        assertInsideRoot(titleNode, initialRoot, "Delete filter dialog title")
        scrollToEnd(decor, initialNodes)
        val nodes = dialogNodes(dialog)
        val root = nodes.first()
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        val delete = clickableForText(nodes, context.getString(R.string.delete))
        assertInsideRoot(cancel, root, "Cancel action")
        assertInsideRoot(delete, root, "Delete action")
        assertTrue(cancel.click())
        assertTrue(delete.click())
        assertEquals(2, dismissed)
        assertEquals(1, deleted)
    }

    @Test
    @Config(qualifiers = "w840dp-h800dp")
    fun wideDialogCapsContentWidthAndKeepsActionsReachable() {
        var confirmed: String? = null
        launch(dark = true, fontScale = 2f) {
            NewFolderDialog(
                onDismiss = {},
                onConfirm = { confirmed = it },
            )
        }
        val dialog = latestDialog()
        val decor = dialogDecor(dialog)
        val nodes = dialogNodes(dialog)
        val scrollable = verticalScrollNode(nodes)
        val density = decor.resources.displayMetrics.density
        assertTrue(
            "Dialog body should stay within the 560dp dialog cap with its 48dp content padding",
            scrollable.boundsInRoot.width <= 512f * density + 1f,
        )
        val root = nodes.first()
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        val okay = clickableForText(nodes, context.getString(R.string.okay_confirmation))
        assertInsideRoot(cancel, root, "Wide cancel action")
        assertInsideRoot(okay, root, "Wide okay action")
        assertTrue(okay.click())
        assertEquals("", confirmed)
    }

    @Test
    @Config(qualifiers = "w320dp-h240dp")
    fun alertDialogKeepsLongTitleAndWrappedActionsReachableInCompactWindow() {
        val longTitle =
            "Replace the existing destination folder and all of its files before continuing"
        val dismissLabel = "Keep current folder"
        val confirmLabel = "Replace all files"
        var dismissed = 0
        var confirmed = 0
        launch(dark = true, fontScale = 2f) {
            RoundSyncAlertDialog(
                onDismissRequest = { dismissed += 1 },
                title = longTitle,
                text = { Text("This action cannot be undone.") },
                confirmButton = {
                    RoundSyncDialogButton(
                        text = confirmLabel,
                        onClick = { confirmed += 1 },
                    )
                },
                dismissButton = {
                    RoundSyncDialogButton(
                        text = dismissLabel,
                        onClick = { dismissed += 1 },
                        primary = false,
                    )
                },
            )
        }
        val dialog = latestDialog()
        val nodes = dialogNodes(dialog)
        val root = nodes.first()
        assertTrue(
            "Long wrapped dialog title should render",
            nodes.any { it.hasText(longTitle) },
        )
        val cancel = clickableForText(nodes, dismissLabel)
        val confirm = clickableForText(nodes, confirmLabel)
        assertInsideRoot(cancel, root, "Dismiss action")
        assertInsideRoot(confirm, root, "Confirm action")
        assertTrue("Dismiss action should be clickable", cancel.click())
        assertTrue("Confirm action should be clickable", confirm.click())
        assertEquals(1, dismissed)
        assertEquals(1, confirmed)
    }

    @Test
    @Config(qualifiers = "w640dp-h140dp")
    fun filePickerEmptyAndErrorStatesScrollInCompactLandscape() {
        val emptyActivity =
            launch(dark = true, fontScale = 2f) {
                FilePickerScreen(
                    state = FilePickerState(rootPath = "/storage", currentPath = "/storage"),
                    onEvent = {},
                )
            }
        val emptyNodes = emptyActivity.composeView.semanticsNodes()
        scrollToEnd(emptyActivity.composeView, emptyNodes)
        val emptyScrollable = verticalScrollNode(emptyActivity.composeView.semanticsNodes())
        assertTrue(
            "Empty state should scroll past the top",
            emptyScrollable.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f,
        )
        relayoutForTest(emptyActivity.composeView)
        assertTrue(
            emptyActivity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(emptyActivity.getString(R.string.empty_folder)) },
        )

        val events = mutableListOf<FilePickerEvent>()
        val errorActivity =
            launch(fontScale = 2f) {
                FilePickerScreen(
                    state =
                        FilePickerState(
                            rootPath = "/storage",
                            currentPath = "/storage",
                            listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                        ),
                    onEvent = { events += it },
                )
            }
        val retry =
            scrollUntilVisibleBySmallSteps(
                errorActivity,
                errorActivity.getString(R.string.retry_failed_sync),
            )
        val errorRoot = errorActivity.composeView.semanticsNodes().first()
        assertTrue(
            "Error state should have scrolled to reach Retry",
            verticalScrollNode(errorActivity.composeView.semanticsNodes(merged = false))
                .config[SemanticsProperties.VerticalScrollAxisRange]
                .value() > 0f,
        )
        assertInsideRoot(retry, errorRoot, "Retry action")
        assertTrue(retry.click())
        assertEquals(listOf<FilePickerEvent>(FilePickerEvent.Retry), events)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun filePickerRowMetadataAndActionsStayInBoundsInCompactLargeFontDarkTheme() {
        val entryName =
            "A very long quarterly report file name that should ellipsize instead of overflowing.txt"
        val entry =
            FilePickerEntry(
                name = entryName,
                path = "/storage/$entryName",
                size = 1_234_567L,
                modTime = System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000,
                isDir = false,
            )
        val state =
            FilePickerState(
                rootPath = "/storage",
                currentPath = "/storage",
                entries = listOf(entry),
            )
        val activity =
            launch(dark = true, fontScale = 2f) {
                FilePickerScreen(state = state, onEvent = {})
            }
        val unmerged = activity.composeView.semanticsNodes(merged = false)
        val nameNode = unmerged.first { it.hasText(entryName) }
        assertInsideActivityRoot(activity, nameNode, "File picker name")

        val metadataNode =
            unmerged.first { node ->
                node.config.contains(SemanticsProperties.Text) &&
                    node.textValues().any { it.contains("1.2 MB") }
            }
        val metadataText = metadataNode.textValues().single()
        assertTrue("Metadata should include the separator: $metadataText", metadataText.contains("•"))
        assertInsideActivityRoot(activity, metadataNode, "File picker metadata")
        assertFilePickerTopBarActions(
            activity,
            listOf(R.string.menu_select_storage, R.string.sort, R.string.select_all),
        )

        val destinationActivity =
            launch(dark = true, fontScale = 2f) {
                FilePickerScreen(
                    state = state.copy(destinationPickerType = true),
                    onEvent = {},
                )
            }
        assertFilePickerTopBarActions(
            destinationActivity,
            listOf(R.string.menu_select_storage, R.string.sort, R.string.new_folder),
        )
    }

    private fun assertFilePickerTopBarActions(
        activity: ShellHostActivity,
        labelResList: List<Int>,
    ) {
        val merged = activity.composeView.semanticsNodes(merged = true)
        val root = activity.composeView.semanticsNodes().first()
        val titleLabel = activity.getString(R.string.file_picker_root_title)
        val titleNode =
            merged.firstOrNull { node ->
                node.hasText(titleLabel) && node.config.contains(SemanticsProperties.Heading)
            }
        assertNotNull("File picker title should remain rendered", titleNode)
        assertInsideRoot(titleNode!!, root, "File picker title")
        labelResList.forEach { labelRes ->
            val label = activity.getString(labelRes)
            val action =
                merged.firstOrNull { node ->
                    node.contentDescriptions().contains(label) &&
                        node.config.contains(SemanticsActions.OnClick)
                }
            assertNotNull("Action '$label' should remain clickable", action)
            assertInsideRoot(action!!, root, "Action '$label'")
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun taskEditorScrollsToWrappedPickerValuesAndKeepsSaveReachable() {
        val longLocalPath = "/storage/emulated/0/Download/Quarterly Reports/2026/Backup/Final"
        var saved = 0
        val activity =
            launch(dark = true, fontScale = 2f) {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            remotes = listOf(remote),
                            remoteId = "drive",
                            remotePath = "backup",
                            localPath = longLocalPath,
                            validationMessageRes =
                                R.string.task_data_validation_error_no_local_path,
                        ),
                    callbacks = taskCallbacks(onSave = { saved += 1 }),
                    onBack = {},
                )
            }
        val density = activity.resources.displayMetrics.density
        val localPathNode =
            scrollUntilVisible(activity) { node ->
                node.hasText(longLocalPath)
            }
        val root = activity.composeView.semanticsNodes().first()
        assertInsideRoot(localPathNode, root, "Wrapped local path picker value")
        assertTrue(
            "Long path must wrap beyond one line at large font: " +
                "height=${localPathNode.boundsInRoot.height}",
            localPathNode.boundsInRoot.height > 60f * density,
        )

        val message = activity.getString(R.string.task_data_validation_error_no_local_path)
        val inlineError =
            scrollUntilVisible(activity) { node ->
                node.hasText(message) && node.boundsInRoot.top < root.boundsInRoot.bottom - 120f
            }
        assertInsideRoot(inlineError, root, "Inline local path error")

        relayoutForTest(activity.composeView)
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val messageNodes = nodes.filter { it.hasText(message) }
        assertTrue("Validation message should render inline and in the save bar", messageNodes.size >= 2)
        messageNodes.forEach { assertInsideRoot(it, root, "Validation message") }
        val saveNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.hasText(activity.getString(R.string.save)) &&
                        it.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Save action should remain reachable", saveNode)
        assertInsideRoot(saveNode!!, root, "Save action")
        assertTrue(saveNode.click())
        assertEquals(1, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun editorSaveBarWrapsLongValidationMessageBeyondThreeLines() {
        val longMessage = List(6) { "validation message" }.joinToString(" ")
        val shortMessage = "Validation"
        val activity =
            launch(dark = true, fontScale = 2f) {
                Column(modifier = Modifier.fillMaxSize()) {
                    EditorSaveBar(
                        label = "Save",
                        enabled = true,
                        onClick = {},
                        validationMessage = shortMessage,
                    )
                    EditorSaveBar(
                        label = "Save",
                        enabled = true,
                        onClick = {},
                        validationMessage = longMessage,
                    )
                }
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val shortNode = nodes.first { it.hasText(shortMessage) }
        val longNode = nodes.first { it.hasText(longMessage) }
        assertInsideRoot(longNode, root, "Long validation summary")
        assertTrue(
            "Validation summary must not truncate at three lines: short=${shortNode.boundsInRoot.height}, " +
                "long=${longNode.boundsInRoot.height}",
            longNode.boundsInRoot.height > shortNode.boundsInRoot.height * 4f,
        )
    }

    @Test
    @Config(qualifiers = "w280dp-h1400dp")
    fun settingsAndPickerControlsWrapLongErrorsAndValuesAtLargeFont() {
        val error = "Select the remote folder again to confirm its location before saving this task"
        val value =
            "/storage/emulated/0/Download/Quarterly Reports/2026/January/Backup/Reports/Final"
        val activity =
            launch(fontScale = 2f) {
                SettingsPage {
                    Text(
                        text = "ref-s",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "ref-l",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    SettingsOutlinedTextField(
                        label = "Task title",
                        value = "Backup",
                        onValueChange = {},
                        errorText = error,
                    )
                    PickerField(
                        label = "Local path",
                        value = value,
                        onClick = {},
                        iconRes = R.drawable.ic_sd_storage,
                        errorText = error,
                    )
                }
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val smallReference = nodes.first { it.hasText("ref-s") }.boundsInRoot.height
        val largeReference = nodes.first { it.hasText("ref-l") }.boundsInRoot.height
        val errorNodes = nodes.filter { it.hasText(error) }
        assertEquals("Both supporting error and picker error should render", 2, errorNodes.size)
        errorNodes.forEach { node ->
            assertInsideRoot(node, root, "Wrapped error")
            assertTrue(
                "Error should wrap beyond three lines: height=${node.boundsInRoot.height}, " +
                    "singleLine=$smallReference",
                node.boundsInRoot.height > smallReference * 3.5f,
            )
        }
        val valueNode = nodes.first { it.hasText(value) }
        assertInsideRoot(valueNode, root, "Wrapped picker value")
        assertTrue(
            "Picker value should wrap beyond four lines: height=${valueNode.boundsInRoot.height}, " +
                "singleLine=$largeReference",
            valueNode.boundsInRoot.height > largeReference * 3.5f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun triggerEditorWrapsInlineErrorsAndKeepsSaveReachableAtLargeFont() {
        var saved = 0
        val activity =
            launch(dark = true, fontScale = 2f) {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            title = "",
                            tasks = emptyList(),
                            validationMessageRes = R.string.trigger_save_notitle,
                        ),
                    callbacks = triggerCallbacks(onSave = { saved += 1 }),
                    onBack = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val message = activity.getString(R.string.trigger_save_notitle)
        val messageNodes = nodes.filter { it.hasText(message) }
        assertTrue("Trigger title error should render", messageNodes.isNotEmpty())
        messageNodes.forEach { assertInsideRoot(it, root, "Trigger validation message") }
        val saveNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.hasText(activity.getString(R.string.save_trigger_button_description)) &&
                        it.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Save trigger action should remain reachable", saveNode)
        assertInsideRoot(saveNode!!, root, "Save trigger action")
        assertTrue(saveNode.click())
        assertEquals(1, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun triggerTimeDialogStaysInsideNarrowPortraitWindowAtLargeFont() {
        val activity =
            launch(fontScale = 2f) {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            title = "Nightly schedule",
                            time = 120,
                            tasks = listOf(TriggerEditorViewModel.TaskOption(1L, "Nightly backup")),
                            targetTaskId = 1L,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val timeRow =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull {
                    it.hasText(activity.getString(R.string.trigger_time_label)) &&
                        it.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Time row should be clickable", timeRow)
        assertTrue(timeRow!!.click())
        pump()
        val dialog = latestDialog()
        val nodes = dialogNodes(dialog)
        val root = nodes.first()
        val density = dialogDecor(dialog).resources.displayMetrics.density
        val surfaceInset = 16f * density
        val dialNumbers =
            nodes.filter { node ->
                node.contentDescriptions().any { it.contains("o'clock") } &&
                    node.boundsInRoot.width > 0f
            }
        assertTrue("Dial numbers should render", dialNumbers.isNotEmpty())
        dialNumbers.forEach { node ->
            assertInsideRoot(node, root, "Time dial number")
            assertTrue(
                "Dial numbers should stay inside the rounded dialog surface: ${node.boundsInRoot}",
                node.boundsInRoot.left >= surfaceInset - 1f &&
                    node.boundsInRoot.right <= root.boundsInRoot.right - surfaceInset + 1f,
            )
        }
        val select = clickableForText(nodes, context.getString(R.string.select))
        val cancel = clickableForText(nodes, context.getString(R.string.cancel))
        assertInsideRoot(select, root, "Select time action")
        assertInsideRoot(cancel, root, "Cancel time action")
    }

    @Test
    @Config(qualifiers = "w280dp-h640dp")
    fun explorerRowsStayInBoundsAndAdaptHeightAtLargeFontInDarkMode() =
        runBlocking {
            SettingsStore(context).setTheme(ActivityHelper.DARK.toString())
            val fileName =
                "A very long quarterly report file name that should wrap or ellipsize cleanly.txt"
            val item =
                FileItem(
                    remote = remote,
                    path = fileName,
                    name = fileName,
                    size = 1_234_567L,
                    modTime = "2026-06-01T00:00:00Z",
                    mimeType = "text/plain",
                    isDir = false,
                    startAtRoot = false,
                )
            val activity =
                launch(fontScale = 2f) {
                    ExplorerScreen(
                        state =
                            ExplorerUiState(
                                initialized = true,
                                currentPath = "//drive",
                                items = listOf(item),
                            ),
                        onEvent = {},
                        thumbnailParamsProvider = { arrayOf("", "0") },
                    )
                }
            val nodes = activity.composeView.semanticsNodes(merged = true)
            val root = activity.composeView.semanticsNodes().first()
            val row =
                nodes.firstOrNull { node ->
                    node.contentDescriptions().any { it.contains(fileName) } &&
                        node.config.contains(SemanticsActions.OnClick)
                }
            assertNotNull("Explorer row should expose its content description", row)
            assertInsideRoot(row!!, root, "Explorer row")
            assertTrue(
                "Explorer metadata should stay in the accessible row description: " +
                    row.contentDescriptions(),
                row.contentDescriptions().any { it.contains("1.2 MB") },
            )
            assertTrue(
                "Explorer row should grow to fit wrapped content at large font: " +
                    "height=${row.boundsInRoot.height}",
                row.boundsInRoot.height > 66f * activity.resources.displayMetrics.density,
            )
        }

    @Test
    @Config(qualifiers = "w360dp-h900dp")
    fun taskRowTitlesWrapInsteadOfTruncatingAtLargeFont() {
        val shortTask =
            Task(1).apply {
                title = "Backup"
                remoteId = "gdrive"
                remoteType = 3
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val longTitle = "RS E2E Copy Task Edited"
        val longTask =
            Task(2).apply {
                title = longTitle
                remoteId = "gdrive"
                remoteType = 3
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val activity =
            launch(fontScale = 2f) {
                TaskListScreen(
                    state =
                        TasksViewModel.UiState(
                            loading = false,
                            tasks = listOf(shortTask, longTask),
                        ),
                    onEvent = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val shortNode = nodes.first { it.hasText("Backup") }
        val longNode = nodes.first { it.hasText(longTitle) }
        assertInsideRoot(longNode, root, "Wrapped task title")
        assertTrue(
            "Task title should wrap instead of truncating: " +
                "short=${shortNode.boundsInRoot.height}, long=${longNode.boundsInRoot.height}",
            longNode.boundsInRoot.height > shortNode.boundsInRoot.height * 1.4f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    fun triggerRowTitlesAndTargetsWrapInsteadOfTruncatingAtLargeFont() {
        val shortTrigger =
            Trigger(1).apply {
                title = "Nightly"
                triggerTarget = 10L
                time = 125
                type = Trigger.TRIGGER_TYPE_SCHEDULE
                isEnabled = true
            }
        val longTitle = "RS E2E Trigger Edited(Copy)"
        val longTarget = "RS E2E Copy Task Edited"
        val longTrigger =
            Trigger(2).apply {
                title = longTitle
                triggerTarget = 20L
                time = 125
                type = Trigger.TRIGGER_TYPE_SCHEDULE
                isEnabled = true
            }
        val activity =
            launch(fontScale = 2f) {
                TriggerListScreen(
                    state =
                        TriggerViewModel.UiState(
                            loading = false,
                            hasTasks = true,
                            triggers = listOf(shortTrigger, longTrigger),
                            taskTitles = mapOf(10L to "Backup", 20L to longTarget),
                        ),
                    onEvent = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val shortTitleNode = nodes.first { it.hasText("Nightly") }
        val longTitleNode = nodes.first { it.hasText(longTitle) }
        assertInsideRoot(longTitleNode, root, "Wrapped trigger title")
        assertTrue(
            "Trigger title should wrap instead of truncating: " +
                "short=${shortTitleNode.boundsInRoot.height}, long=${longTitleNode.boundsInRoot.height}",
            longTitleNode.boundsInRoot.height > shortTitleNode.boundsInRoot.height * 1.4f,
        )
        val shortTargetNode = nodes.first { it.hasText("Backup") }
        val longTargetNode = nodes.first { it.hasText(longTarget) }
        assertInsideRoot(longTargetNode, root, "Wrapped trigger task target")
        assertTrue(
            "Trigger task target should wrap instead of truncating: " +
                "short=${shortTargetNode.boundsInRoot.height}, long=${longTargetNode.boundsInRoot.height}",
            longTargetNode.boundsInRoot.height > shortTargetNode.boundsInRoot.height * 1.4f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp")
    fun logFilteredEmptyStateClearActionRemainsReachableInCompactLargeFontLayout() {
        val staleEntry = LogEntryUi("Started Sync", "uploaded file", 1L, SyncLog.TYPE_INFO)
        val activity =
            launch(dark = true, fontScale = 2f) {
                LogScreen(
                    state =
                        LogViewModel.UiState(
                            entries = listOf(staleEntry),
                            loading = false,
                            loadFailed = true,
                        ),
                    onRetry = {},
                )
            }
        val searchField =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.config.contains(SemanticsProperties.EditableText) }
        assertNotNull("Search field should be present", searchField)
        val setText =
            checkNotNull(searchField!!.config[SemanticsActions.SetText].action) {
                "Search field should expose SetText"
            }
        assertTrue(setText.invoke(AnnotatedString("missing entry")))
        pump()

        val noResultsTitle = activity.getString(R.string.log_no_results_title)
        val clearLabel = activity.getString(R.string.log_clear_filters)
        scrollToEnd(activity.composeView, activity.composeView.semanticsNodes())
        val root = activity.composeView.semanticsNodes().first()
        val mergedNodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Filtered empty state title should remain present",
            mergedNodes.any { it.hasText(noResultsTitle) },
        )
        val clearAction =
            mergedNodes.firstOrNull { node ->
                node.hasText(clearLabel) && node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Clear filters action should be present", clearAction)
        assertInsideRoot(clearAction!!, root, "Clear filters action")
        assertTrue("Clear filters action should be clickable", clearAction.click())
        pump()
        relayoutForTest(activity.composeView)
        pump()
        scrollToEnd(activity.composeView, activity.composeView.semanticsNodes())

        val restoredNodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Clearing filters should restore the stale entry",
            restoredNodes.any { it.hasText(staleEntry.title) },
        )
        assertTrue(
            "No-results state should disappear after clearing filters",
            restoredNodes.none { it.hasText(noResultsTitle) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h1000dp")
    fun logRowTitlesWrapInsteadOfTruncatingAtLargeFont() {
        val longTitle = "RS E2E Copy Task Edited sync successful"
        val activity =
            launch(fontScale = 2f) {
                LogScreen(
                    state =
                        LogViewModel.UiState(
                            loading = false,
                            entries =
                                listOf(
                                    LogEntryUi("Sync", "short details", 1L, SyncLog.TYPE_INFO),
                                    LogEntryUi(longTitle, "long details", 2L, SyncLog.TYPE_INFO),
                                ),
                        ),
                    onRetry = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = false)
        val root = activity.composeView.semanticsNodes().first()
        val shortNode = nodes.first { it.hasText("Sync") }
        val longNode = nodes.first { it.hasText(longTitle) }
        assertInsideRoot(longNode, root, "Wrapped log title")
        assertTrue(
            "Log title should wrap instead of truncating: " +
                "short=${shortNode.boundsInRoot.height}, long=${longNode.boundsInRoot.height}",
            longNode.boundsInRoot.height > shortNode.boundsInRoot.height * 1.4f,
        )
    }
}
