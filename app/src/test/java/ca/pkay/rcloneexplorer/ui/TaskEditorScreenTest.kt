package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskEditorScreenTest {
    private val standardLabels =
        listOf(
            "Sync local to remote",
            "Sync remote to local",
            "Copy local to remote",
            "Copy remote to local",
        )

    @Test
    fun standardDirectionsDoNotExposeBidirectionalOption() {
        for (direction in 1..4) {
            val options =
                taskDirectionOptions(
                    currentDirection = direction,
                    standardLabels = standardLabels,
                    bidirectionalLabel = "Bidirectional",
                )
            assertEquals(4, options.size)
            assertTrue(options.none { it.direction == SyncDirectionObject.SYNC_BIDIRECTIONAL })
            assertTrue(options.none { it.direction == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL })
            assertEquals(direction - 1, taskDirectionSelectedIndex(options, direction))
        }
    }

    @Test
    fun persistedInitialBidirectionalIsShownInsteadOfClampedToCopyOption() {
        val options =
            taskDirectionOptions(
                currentDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                standardLabels = standardLabels,
                bidirectionalLabel = "Bidirectional",
            )

        assertEquals(5, options.size)
        assertEquals(4, taskDirectionSelectedIndex(options, SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL))
        assertEquals("Bidirectional", options[4].label)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, options[4].direction)
        assertEquals(
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
            options[3].direction,
        )
    }

    @Test
    fun persistedIncrementalBidirectionalIsShownAccuratelyAndCanMoveToStandardDirection() {
        val options =
            taskDirectionOptions(
                currentDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
                standardLabels = standardLabels,
                bidirectionalLabel = "Bidirectional",
            )

        assertEquals(5, options.size)
        assertEquals(4, taskDirectionSelectedIndex(options, SyncDirectionObject.SYNC_BIDIRECTIONAL))
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, options[4].direction)
        assertEquals(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, options[0].direction)
        assertFalse(options.take(4).any { it.direction > 4 })
    }

    @Test
    fun conflictReloadActionRemainsVisibleWhenErrorMessageIsCleared() {
        val conflictWithoutMessage =
            TaskEditorViewModel.UiState(
                reloadRequired = true,
                errorMessageRes = null,
            )
        assertEquals(
            TaskEditorErrorPresentation(
                messageRes = R.string.agent3_task_edit_conflict_reload,
                showReloadAction = true,
            ),
            taskEditorErrorPresentation(conflictWithoutMessage),
        )

        val conflictWithGenericError =
            conflictWithoutMessage.copy(errorMessageRes = R.string.operation_failed)
        assertEquals(
            TaskEditorErrorPresentation(
                messageRes = R.string.agent3_task_edit_conflict_reload,
                showReloadAction = true,
            ),
            taskEditorErrorPresentation(conflictWithGenericError),
        )
    }

    @Test
    fun deletedTaskRetainsSpecificMessageAndReloadAction() {
        val state =
            TaskEditorViewModel.UiState(
                reloadRequired = true,
                errorMessageRes = R.string.taskactivity_task_not_found,
            )
        assertEquals(
            TaskEditorErrorPresentation(
                messageRes = R.string.taskactivity_task_not_found,
                showReloadAction = true,
            ),
            taskEditorErrorPresentation(state),
        )
    }

    @Test
    fun nonConflictErrorsDoNotShowReloadAction() {
        assertEquals(
            TaskEditorErrorPresentation(
                messageRes = R.string.operation_failed,
                showReloadAction = false,
            ),
            taskEditorErrorPresentation(
                TaskEditorViewModel.UiState(errorMessageRes = R.string.operation_failed),
            ),
        )
        assertNull(
            taskEditorErrorPresentation(TaskEditorViewModel.UiState()),
        )
    }
}
