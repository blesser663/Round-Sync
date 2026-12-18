package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BlueUiEditorPickerConsistencyTest {
    private val remote = RemoteItem("drive", "drive")

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
    }

    private fun launch(content: @Composable () -> Unit): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                        content()
                    }
                }
                flushComposeTasks(24)
            }

    private fun taskCallbacks(
        onReload: () -> Unit = {},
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
        onDeleteFilter = {},
        onFailFollowupSelected = {},
        onSuccessFollowupSelected = {},
        onReload = onReload,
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

    private fun file(
        name: String,
        isDir: Boolean = false,
    ) = FileItem(
        remote = remote,
        path = name,
        name = name,
        size = 0,
        modTime = "2026-06-01T00:00:00Z",
        mimeType = if (isDir) "inode/directory" else "text/plain",
        isDir = isDir,
        startAtRoot = false,
    )

    @Test
    fun taskEditorLoadingExposesAccessibleFeedback() {
        val loadingActivity =
            launch {
                TaskEditorScreen(
                    state = TaskEditorViewModel.UiState(loading = true),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val loadingLabel = loadingActivity.getString(R.string.task_editor_loading)
        val loadingNodes = loadingActivity.composeView.semanticsNodes(merged = true)
        assertTrue(loadingNodes.flatMap { it.textValues() }.contains(loadingLabel))
        assertTrue(loadingNodes.flatMap { it.contentDescriptions() }.contains(loadingLabel))
    }

    @Test
    fun taskEditorSavingExposesAccessibleFeedback() {
        val savingActivity =
            launch {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            saving = true,
                            remotes = listOf(remote),
                        ),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val savingLabel = savingActivity.getString(R.string.task_editor_saving)
        val savingNodes = savingActivity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Saving task should expose a progress indicator description",
            savingNodes.flatMap { it.contentDescriptions() }.contains(savingLabel),
        )
    }

    @Test
    fun triggerEditorLoadingExposesAccessibleFeedback() {
        val loadingActivity =
            launch {
                TriggerEditorScreen(
                    state = TriggerEditorViewModel.UiState(loading = true),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val loadingLabel = loadingActivity.getString(R.string.trigger_editor_loading)
        val loadingNodes = loadingActivity.composeView.semanticsNodes(merged = true)
        assertTrue(loadingNodes.flatMap { it.textValues() }.contains(loadingLabel))
        assertTrue(loadingNodes.flatMap { it.contentDescriptions() }.contains(loadingLabel))
    }

    @Test
    fun triggerEditorSavingExposesAccessibleFeedback() {
        val savingActivity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            saving = true,
                            tasks = listOf(Task(1).apply { title = "Backup" }),
                            targetTaskId = 1L,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val savingLabel = savingActivity.getString(R.string.trigger_editor_saving)
        val savingNodes = savingActivity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Saving trigger should expose a progress indicator description",
            savingNodes.flatMap { it.contentDescriptions() }.contains(savingLabel),
        )
    }

    private fun assertCardNoteInset(
        activity: ShellHostActivity,
        text: String,
    ) {
        val density = activity.resources.displayMetrics.density
        val minInset =
            (RoundSyncSpacing.PageHorizontal + RoundSyncSpacing.CardHorizontal).value * density
        val node =
            activity.composeView
                .semanticsNodes(merged = false)
                .first { it.hasText(text) }
        assertTrue(
            "Card notes must stay inset from the card border, " +
                "bounds=${node.boundsInRoot}, minLeft=${minInset}px",
            node.boundsInRoot.left >= minInset - 1f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h2400dp")
    fun taskEditorShowsInlinePathValidationError() {
        val activity =
            launch {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            remotes = listOf(remote),
                            validationMessageRes = R.string.task_data_validation_error_no_local_path,
                        ),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val message = activity.getString(R.string.task_data_validation_error_no_local_path)
        assertTrue(
            "Local path validation error should render inline next to its picker",
            activity.composeView
                .semanticsNodes(merged = false)
                .flatMap { it.textValues() }
                .contains(message),
        )
        assertCardNoteInset(activity, activity.getString(R.string.task_hint_wifi_ignore_defaults))
    }

    @Test
    fun triggerEditorShowsInlineTitleValidationError() {
        val titleActivity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            tasks = listOf(Task(1).apply { title = "Backup" }),
                            targetTaskId = 1L,
                            validationMessageRes = R.string.trigger_save_notitle,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        assertTrue(
            titleActivity.composeView
                .semanticsNodes(merged = false)
                .flatMap { it.textValues() }
                .contains(titleActivity.getString(R.string.trigger_save_notitle)),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h2400dp")
    fun triggerEditorShowsInlineTaskValidationError() {
        val taskActivity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            title = "Run backup",
                            tasks = emptyList(),
                            validationMessageRes = R.string.trigger_save_notasks,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val message = taskActivity.getString(R.string.trigger_save_notasks)
        assertTrue(
            taskActivity.composeView
                .semanticsNodes(merged = false)
                .flatMap { it.textValues() }
                .contains(message),
        )
        assertCardNoteInset(taskActivity, message)
    }

    @Test
    fun explorerErrorStateShowsInlineMessageAndRetry() {
        val events = mutableListOf<ExplorerEvent>()
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            remoteName = remote.name,
                            remoteDisplayName = "My Drive",
                            currentPath = "//drive",
                            breadcrumbs = listOf(ExplorerBreadcrumb("My Drive", "//drive")),
                            initialized = true,
                            directoryError = ExplorerDirectoryError.GENERIC,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val errorMessage = activity.getString(R.string.error_getting_dir_content)
        val retryLabel = activity.getString(R.string.retry_failed_sync)
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText(errorMessage) })
        assertNotNull(activity.composeView.findTagged(R.id.explorer_error, merged = false))
        val retryNode = nodes.firstOrNull { it.hasText(retryLabel) }
        assertNotNull("Explorer error state should offer retry", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.Refresh), events)
    }

    @Test
    fun explorerLocalStorageErrorUsesSpecificMessage() {
        val activity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            remoteName = remote.name,
                            remoteDisplayName = "Local",
                            currentPath = "//drive",
                            initialized = true,
                            directoryError = ExplorerDirectoryError.LOCAL_STORAGE_UNAVAILABLE,
                        ),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(activity.getString(R.string.local_storage_unavailable)) },
        )
    }

    @Test
    fun explorerLoadingStatePreservesLegacySelector() {
        val loadingActivity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(loading = true, initialized = false),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val loadingLabel = loadingActivity.getString(R.string.loading)
        assertNotNull(loadingActivity.composeView.findTagged(R.id.explorer_loading, merged = false))
        assertTrue(
            loadingActivity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.contentDescriptions() }
                .contains(loadingLabel),
        )
    }

    @Test
    fun explorerEmptyStatePreservesLegacySelector() {
        val emptyActivity =
            launch {
                ExplorerScreen(
                    state = ExplorerUiState(initialized = true, items = emptyList()),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertNotNull(emptyActivity.composeView.findTagged(R.id.empty_folder_view, merged = false))
        assertTrue(
            emptyActivity.composeView
                .semanticsNodes(merged = true)
                .any { it.hasText(emptyActivity.getString(R.string.empty_folder)) },
        )
        assertTrue(
            "Idle explorer pull-to-refresh must not expose phantom progress semantics",
            emptyActivity.composeView
                .semanticsNodes(merged = true)
                .none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }

    @Test
    fun explorerSearchEmptyStatePreservesLegacySelector() {
        val searchActivity =
            launch {
                ExplorerScreen(
                    state =
                        ExplorerUiState(
                            initialized = true,
                            items = emptyList(),
                            searchMode = true,
                            searchString = "zzz",
                        ),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        assertNotNull(searchActivity.composeView.findTagged(R.id.no_search_results_view, merged = false))
    }

    @Test
    fun remotePickerErrorStateShowsInlineMessageAndDispatchesRefresh() {
        val events = mutableListOf<RemoteFolderPickerEvent>()
        val activity =
            launch {
                RemoteFolderPickerScreen(
                    state =
                        RemoteFolderPickerViewModel.UiState(
                            initialized = true,
                            currentPath = "//drive",
                            breadcrumbs = listOf(RemoteFolderPickerBreadcrumb("My Drive", "//drive")),
                            directoryError = true,
                        ),
                    onEvent = { events += it },
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val errorMessage = activity.getString(R.string.error_getting_dir_content)
        val retryLabel = activity.getString(R.string.retry_failed_sync)
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(nodes.any { it.hasText(errorMessage) })
        val retryNode = nodes.firstOrNull { it.hasText(retryLabel) }
        assertNotNull("Remote picker error state should offer retry", retryNode)
        assertTrue(retryNode!!.click())
        assertEquals(listOf<RemoteFolderPickerEvent>(RemoteFolderPickerEvent.Refresh), events)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun remotePickerCapsListWidthAndCentersContentOnWideScreens() {
        val activity =
            launch {
                RemoteFolderPickerScreen(
                    state =
                        RemoteFolderPickerViewModel.UiState(
                            initialized = true,
                            currentPath = "//drive",
                            breadcrumbs = listOf(RemoteFolderPickerBreadcrumb("My Drive", "//drive")),
                            items = listOf(file("folder", isDir = true)),
                        ),
                    onEvent = {},
                    thumbnailParamsProvider = { arrayOf("", "0") },
                )
            }
        val density = activity.resources.displayMetrics.density
        val row =
            activity.composeView
                .semanticsNodes(merged = true)
                .first { it.hasText("folder") && it.config.contains(SemanticsActions.OnClick) }
        val maxWidthPx = 600f * density + 1f
        assertTrue(
            "Remote picker rows should be capped to the shared tablet width, was ${row.boundsInRoot.width / density}dp",
            row.boundsInRoot.width <= maxWidthPx,
        )
        val viewWidth = activity.composeView.width
        assertTrue(
            "Remote picker content should remain centered, bounds=${row.boundsInRoot}, viewWidth=$viewWidth",
            abs(row.boundsInRoot.left - (viewWidth - row.boundsInRoot.right)) <= 2f,
        )
        assertTrue(
            "Idle remote picker pull-to-refresh must not expose phantom progress semantics",
            activity.composeView
                .semanticsNodes(merged = true)
                .none { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) },
        )
    }
}
