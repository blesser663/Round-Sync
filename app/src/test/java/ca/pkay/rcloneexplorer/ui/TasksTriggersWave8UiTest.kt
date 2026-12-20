package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.TriggerViewModel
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
class TasksTriggersWave8UiTest {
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

    private fun taskCallbacks(onSave: () -> Unit = {}) =
        TaskEditorCallbacks(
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
            onReload = {},
            onSave = onSave,
        )

    private fun triggerCallbacks(onWeekdayChange: (Int, Boolean) -> Unit = { _, _ -> }) =
        TriggerEditorCallbacks(
            onTitleChange = {},
            onEnabledChange = {},
            onTypeSelected = {},
            onIntervalSelected = {},
            onTimeChange = { _, _ -> },
            onWeekdayChange = onWeekdayChange,
            onTargetTaskSelected = {},
            onSave = {},
        )

    @Test
    fun triggerWeekdayChipsExposeFullLabelsSelectionAndDispatchCallbacks() {
        var changedDay: Int? = null
        var changedValue: Boolean? = null
        val activity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            title = "Nightly",
                            time = 120,
                            weekdaysMask = 0b01111111,
                            tasks = listOf(TriggerEditorViewModel.TaskOption(1L, "Backup")),
                            targetTaskId = 1L,
                        ),
                    callbacks =
                        triggerCallbacks { day, enabled ->
                            changedDay = day
                            changedValue = enabled
                        },
                    onBack = {},
                )
            }
        val monday = activity.getString(R.string.monday)
        val mondayNode =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { node ->
                    node.contentDescriptions().contains(monday) &&
                        node.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Weekday chip should expose the full weekday label", mondayNode)
        assertTrue(
            "Selected weekday chip should expose selected state",
            mondayNode!!.config.contains(SemanticsProperties.Selected) &&
                mondayNode.config[SemanticsProperties.Selected],
        )
        assertTrue("Weekday chip should be clickable", mondayNode.click())
        assertEquals(Trigger.TRIGGER_DAY_MON, changedDay)
        assertEquals(false, changedValue)

        val shortLabel = activity.getString(R.string.weekday_shorthand_mon)
        assertTrue(
            "Weekday chips should not announce shorthand labels separately",
            activity.composeView
                .semanticsNodes(merged = true)
                .none { it.hasText(shortLabel) },
        )
    }

    @Test
    fun editorSaveBarShowsVisibleTextAndPreservesDisabledSemantics() {
        val disabledActivity =
            launch {
                TaskEditorScreen(
                    state = TaskEditorViewModel.UiState(loading = false, remotes = emptyList()),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val disabledSave =
            disabledActivity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Save") && it.config.contains(SemanticsProperties.Role) }
        assertNotNull("Save action should expose its visible label", disabledSave)
        assertEquals(Role.Button, disabledSave!!.config[SemanticsProperties.Role])
        assertTrue(
            "Disabled save action should keep disabled semantics",
            disabledSave.config.contains(SemanticsProperties.Disabled),
        )

        var saved = 0
        val enabledActivity =
            launch {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            remotes = listOf(remote),
                        ),
                    callbacks = taskCallbacks { saved += 1 },
                    onBack = {},
                )
            }
        val enabledSave =
            enabledActivity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText("Save") && it.config.contains(SemanticsProperties.Role) }
        assertNotNull("Enabled save action should expose its visible label", enabledSave)
        assertFalse(enabledSave!!.config.contains(SemanticsProperties.Disabled))
        assertTrue(enabledSave.click())
        assertEquals(1, saved)
    }

    @Test
    fun openRemoteFilterReflectsSameIdTaskMovingToAnotherRemote() {
        fun stateFor(
            remote: String,
            revision: Long,
        ) = TasksViewModel.UiState(
            loading = false,
            tasks = listOf(Task(1).apply { remoteId = remote }),
            revision = revision,
        )
        var state by mutableStateOf(stateFor("first-drive", 1))
        val activity =
            launch {
                TaskRemoteFilterBar(state, expanded = true, onExpandedChange = {}, onEvent = {})
            }

        fun labels() = activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

        assertTrue("first-drive" in labels())
        state = stateFor("second-drive", 2)
        flushComposeTasks(24)
        assertTrue("second-drive" in labels())
        assertFalse("first-drive" in labels())
    }

    @Test
    fun triggerPickerRefreshesTaskTitleWithoutChangingTheTargetId() {
        fun editorState(title: String) =
            TriggerEditorViewModel.UiState(
                loading = false,
                title = "Nightly schedule",
                tasks = listOf(TriggerEditorViewModel.TaskOption(1L, "Target $title")),
                targetTaskId = 1L,
            )
        var state by mutableStateOf(editorState("Before"))
        val activity =
            launch {
                TriggerEditorScreen(state = state, callbacks = triggerCallbacks(), onBack = {})
            }

        fun labels() = activity.composeView.semanticsNodes(merged = true).flatMap { it.textValues() }

        assertTrue("Target Before" in labels())
        state = editorState("After")
        flushComposeTasks(24)
        assertTrue("Target After" in labels())
        assertFalse("Target Before" in labels())
    }

    @Test
    fun taskListRefreshesChangedTitleForSameTaskId() {
        fun task(title: String) =
            Task(1).apply {
                this.title = title
                remoteId = "gdrive"
                remoteType = 3
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        var state by
            mutableStateOf(
                TasksViewModel.UiState(
                    loading = false,
                    tasks = listOf(task("Backup")),
                    revision = 1,
                ),
            )
        val activity =
            launch {
                TaskListScreen(
                    state = state,
                    onEvent = {},
                )
            }
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.textValues() }
                .contains("Backup"),
        )
        state =
            TasksViewModel.UiState(
                loading = false,
                tasks = listOf(task("Backup Edited")),
                revision = 2,
            )
        flushComposeTasks(24)
        val texts =
            activity.composeView
                .semanticsNodes(merged = true)
                .flatMap { it.textValues() }
        assertTrue("Refreshed title should be rendered", texts.contains("Backup Edited"))
        assertFalse("Previous title should be replaced", texts.contains("Backup"))
    }

    @Test
    fun taskListRowExposesDirectionPathLabelsAndOptions() {
        val task =
            Task(1).apply {
                title = "Backup"
                remoteId = "gdrive"
                remoteType = 3
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val activity =
            launch {
                TaskListScreen(
                    state = TasksViewModel.UiState(loading = false, tasks = listOf(task)),
                    onEvent = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        assertTrue(
            "Task row should keep the accessible direction description",
            nodes.any { it.contentDescriptions().contains("Direction: Copy") },
        )
        assertTrue(
            "Task options menu should keep its accessible label",
            nodes.any {
                it.contentDescriptions().contains(activity.getString(R.string.agent1_task_options_content_description))
            },
        )
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains("Backup"))
        assertTrue(texts.contains("/sdcard/photos"))
        assertTrue(texts.contains("photos"))
    }

    @Test
    fun taskListRemoteFilterShowsSelectedChipClearActionAndOnlyMatchingTasks() {
        val driveTask =
            Task(1).apply {
                title = "Drive backup"
                remoteId = "drive"
                remoteType = RemoteItem.GOOGLE_DRIVE
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val dropboxTask =
            Task(2).apply {
                title = "Dropbox backup"
                remoteId = "dropbox"
                remoteType = RemoteItem.DROPBOX
                remotePath = "docs"
                localPath = "/sdcard/docs"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val events = mutableListOf<TaskListEvent>()
        val activity =
            launch {
                TaskListScreen(
                    state =
                        TasksViewModel.UiState(
                            loading = false,
                            tasks = listOf(dropboxTask, driveTask),
                            remotes = listOf(remote),
                            remoteFilterId = "drive",
                        ),
                    onEvent = { events += it },
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains("Drive backup"))
        assertFalse(texts.contains("Dropbox backup"))
        val selectedChip =
            nodes.firstOrNull { node ->
                node.config.contains(SemanticsProperties.Selected) &&
                    node.config[SemanticsProperties.Selected] &&
                    node.hasText("drive")
            }
        assertNotNull("Selected remote filter chip should expose its label and selected state", selectedChip)
        val clearLabel = activity.getString(R.string.tasks_clear_remote_filter)
        val clearButton =
            nodes.firstOrNull { node ->
                node.hasText(clearLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Filter bar should include an accessible Clear action", clearButton)
        assertTrue(clearButton!!.click())
        assertEquals(listOf<TaskListEvent>(TaskListEvent.ClearRemoteFilter), events)
    }

    @Test
    fun taskListUnfilteredOffersRemoteFilterControlWhenRemotesLoaded() {
        val task =
            Task(1).apply {
                title = "Drive backup"
                remoteId = "drive"
                remoteType = RemoteItem.GOOGLE_DRIVE
                remotePath = "photos"
                localPath = "/sdcard/photos"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val events = mutableListOf<TaskListEvent>()
        val activity =
            launch {
                TaskListScreen(
                    state =
                        TasksViewModel.UiState(
                            loading = false,
                            tasks = listOf(task),
                            remotes = listOf(remote),
                        ),
                    onEvent = { events += it },
                )
            }
        val filterLabel = activity.getString(R.string.tasks_filter_by_remote)
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val filterChip =
            nodes.firstOrNull { node ->
                node.hasText(filterLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Tasks screen should expose a reachable remote filter control", filterChip)
        assertTrue(
            "Unfiltered filter control should not be marked selected",
            !filterChip!!.config.contains(SemanticsProperties.Selected) ||
                !filterChip.config[SemanticsProperties.Selected],
        )
        assertFalse(
            "Clear action should only appear while a remote filter is active",
            nodes.any { it.hasText(activity.getString(R.string.tasks_clear_remote_filter)) },
        )
        assertTrue("Filter control should open the remote selector", filterChip.click())
        flushComposeTasks()
        val remoteOption =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { node ->
                    node.hasText("drive") &&
                        node.config.contains(SemanticsActions.OnClick)
                }
        assertNotNull("Remote selector should list loaded remotes", remoteOption)
        assertTrue("Selecting a remote should dispatch the filter", remoteOption!!.click())
        assertEquals(listOf<TaskListEvent>(TaskListEvent.SetRemoteFilter("drive")), events)
    }

    @Test
    fun taskListRemoteFilterShowsEmptyStateWhenNoTaskMatches() {
        val dropboxTask =
            Task(2).apply {
                title = "Dropbox backup"
                remoteId = "dropbox"
                remoteType = RemoteItem.DROPBOX
                remotePath = "docs"
                localPath = "/sdcard/docs"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val activity =
            launch {
                TaskListScreen(
                    state =
                        TasksViewModel.UiState(
                            loading = false,
                            tasks = listOf(dropboxTask),
                            remoteFilterId = "drive",
                        ),
                    onEvent = {},
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue(texts.contains(activity.getString(R.string.tasks_no_remote_tasks)))
        assertFalse(texts.contains("Dropbox backup"))
    }

    @Test
    fun triggerListRowShowsPausedStatusWeekdayPillsAndAccessibleToggle() {
        val trigger =
            Trigger(1).apply {
                title = "Nightly"
                triggerTarget = 7L
                time = 125
                type = Trigger.TRIGGER_TYPE_SCHEDULE
                setWeekdays(0b01010101)
                isEnabled = false
            }
        val events = mutableListOf<TriggerListEvent>()
        val activity =
            launch {
                TriggerListScreen(
                    state =
                        TriggerViewModel.UiState(
                            loading = false,
                            hasTasks = true,
                            triggers = listOf(trigger),
                            taskTitles = mapOf(7L to "Backup"),
                        ),
                    onEvent = { events += it },
                )
            }
        val nodes = activity.composeView.semanticsNodes(merged = true)
        val texts = nodes.flatMap { it.textValues() }
        assertTrue("Paused trigger should show its status tag", texts.contains("Paused"))
        assertTrue(texts.contains("Backup"))
        val expectedTime = formatTriggerTime(activity, trigger.time)
        assertTrue(
            "Schedule summary should include the time",
            texts.any { it.contains(expectedTime) },
        )

        val monday = activity.getString(R.string.monday)
        val mondayPill =
            nodes.firstOrNull { node ->
                node.contentDescriptions().contains(monday) &&
                    node.config.contains(SemanticsProperties.StateDescription)
            }
        assertNotNull("Enabled weekday pill should expose its full day label", mondayPill)
        assertEquals(
            activity.getString(R.string.enabled),
            mondayPill!!.config[SemanticsProperties.StateDescription],
        )

        val enableLabel = activity.getString(R.string.agent1_enable_trigger)
        val toggle =
            nodes.firstOrNull { node ->
                node.contentDescriptions().contains(enableLabel) &&
                    node.config.contains(SemanticsActions.OnClick)
            }
        assertNotNull("Disabled trigger toggle should expose enable action", toggle)
        assertEquals(
            activity.getString(R.string.a11y_disabled),
            toggle!!.config[SemanticsProperties.StateDescription],
        )
        assertTrue(toggle.click())
        assertEquals(listOf<TriggerListEvent>(TriggerListEvent.Toggle(trigger, true)), events)
    }
}
