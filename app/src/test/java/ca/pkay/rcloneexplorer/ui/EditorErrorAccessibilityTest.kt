package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EditorErrorAccessibilityTest {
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

    private fun taskCallbacks() =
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
            onSave = {},
        )

    private fun triggerCallbacks() =
        TriggerEditorCallbacks(
            onTitleChange = {},
            onEnabledChange = {},
            onTypeSelected = {},
            onIntervalSelected = {},
            onTimeChange = { _, _ -> },
            onWeekdayChange = { _, _ -> },
            onTargetTaskSelected = {},
            onSave = {},
        )

    private fun SemanticsNode.isPoliteLiveRegion(): Boolean =
        config.contains(SemanticsProperties.LiveRegion) &&
            config[SemanticsProperties.LiveRegion] == LiveRegionMode.Polite

    private fun SemanticsNode.containsText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) &&
            config[SemanticsProperties.Text].any { it.text == text }

    @Test
    fun taskEditorInlineAndBannerErrorsAreLiveRegions() {
        val pathActivity =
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
        val pathMessage = pathActivity.getString(R.string.task_data_validation_error_no_local_path)
        val pathNodes = pathActivity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Path validation error should be announced as a polite live region",
            pathNodes.any { it.containsText(pathMessage) && it.isPoliteLiveRegion() },
        )

        val bannerActivity =
            launch {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            remotes = listOf(remote),
                            errorMessageRes = R.string.operation_failed,
                        ),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val bannerNodes = bannerActivity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Task error banner should be announced as a polite live region",
            bannerNodes.any { it.isPoliteLiveRegion() },
        )
        assertTrue(
            bannerNodes.any { it.containsText(bannerActivity.getString(R.string.operation_failed)) },
        )
    }

    @Test
    fun taskEditorFollowupValidationIsLiveRegion() {
        val activity =
            launch {
                TaskEditorScreen(
                    state =
                        TaskEditorViewModel.UiState(
                            loading = false,
                            remotes = listOf(remote),
                            validationMessageRes = R.string.agent3_task_edit_followup_cycle,
                        ),
                    callbacks = taskCallbacks(),
                    onBack = {},
                )
            }
        val message = activity.getString(R.string.agent3_task_edit_followup_cycle)
        assertTrue(
            activity.composeView
                .semanticsNodes(merged = false)
                .any { it.containsText(message) && it.isPoliteLiveRegion() },
        )
    }

    @Test
    fun triggerEditorValidationErrorsAreLiveRegions() {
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
        val titleMessage = titleActivity.getString(R.string.trigger_save_notitle)
        assertTrue(
            "Trigger title validation error should be announced as a polite live region",
            titleActivity.composeView
                .semanticsNodes(merged = false)
                .any { it.containsText(titleMessage) && it.isPoliteLiveRegion() },
        )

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
        val taskMessage = taskActivity.getString(R.string.trigger_save_notasks)
        assertTrue(
            taskActivity.composeView
                .semanticsNodes(merged = false)
                .any { it.containsText(taskMessage) && it.isPoliteLiveRegion() },
        )
    }

    @Test
    fun triggerEditorOperationErrorBannerIsLiveRegion() {
        val bannerActivity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            errorMessageRes = R.string.operation_failed,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val bannerNodes = bannerActivity.composeView.semanticsNodes(merged = false)
        assertTrue(
            "Trigger error banner should be announced as a polite live region",
            bannerNodes.any { it.isPoliteLiveRegion() },
        )
        assertTrue(
            bannerNodes.any { it.containsText(bannerActivity.getString(R.string.operation_failed)) },
        )
    }
}
