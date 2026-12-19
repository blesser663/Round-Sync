package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TasksViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeScheduler : TriggerScheduler {
        val cancelledIds = mutableListOf<Long>()

        override suspend fun queueTrigger() = Unit

        override suspend fun queueSingleTrigger(trigger: Trigger) = Unit

        override fun cancelTrigger(triggerId: Long) {
            cancelledIds += triggerId
        }
    }

    @Test
    fun refreshCopyAndDeleteDriveImmutableState() =
        runTest {
            val original =
                Task(1).apply {
                    title = "Backup"
                    remoteId = "gdrive"
                    remotePath = "photos"
                    localPath = "/sdcard/photos"
                }
            val repository = FakeDataRepository(tasks = mutableListOf(original))
            val viewModel = TasksViewModel(repository)

            viewModel.refresh()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.loading)
            assertEquals(listOf(original), viewModel.state.value.tasks)

            val copy = original.duplicate(newId = 0).apply { title = "Backup copy" }
            viewModel.copyTask(copy)
            advanceUntilIdle()
            val created =
                viewModel.state.value.tasks
                    .last()
            assertEquals("Backup copy", created.title)
            assertEquals("gdrive", created.remoteId)
            assertTrue(created.id > 0)
            assertEquals(2, viewModel.state.value.tasks.size)

            viewModel.deleteTask(original)
            advanceUntilIdle()
            assertEquals(
                listOf(created.id),
                viewModel.state.value.tasks
                    .map { it.id },
            )
        }

    @Test
    fun deletingTaskDisablesTriggersTargetingItAndLeavesOtherTriggersAlone() =
        runTest {
            val removed = Task(1).apply { title = "Removed" }
            val remaining = Task(2).apply { title = "Remaining" }
            val triggerForRemoved =
                Trigger(10).apply {
                    title = "For removed"
                    isEnabled = true
                    triggerTarget = removed.id
                }
            val disabledTriggerForRemoved =
                Trigger(11).apply {
                    title = "Disabled for removed"
                    isEnabled = false
                    triggerTarget = removed.id
                }
            val triggerForRemaining =
                Trigger(12).apply {
                    title = "For remaining"
                    isEnabled = true
                    triggerTarget = remaining.id
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(removed, remaining),
                    triggers =
                        mutableListOf(
                            triggerForRemoved,
                            disabledTriggerForRemoved,
                            triggerForRemaining,
                        ),
                )
            val scheduler = FakeScheduler()
            val viewModel = TasksViewModel(repository, scheduler)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.deleteTask(removed)
            advanceUntilIdle()

            assertEquals(
                listOf(remaining.id),
                viewModel.state.value.tasks
                    .map { it.id },
            )
            assertEquals(listOf(10L, 11L), scheduler.cancelledIds)
            val disabled = repository.triggers.single { it.id == 10L }
            assertFalse(disabled.isEnabled)
            assertEquals(removed.id, disabled.triggerTarget)
            assertFalse(repository.triggers.single { it.id == 11L }.isEnabled)
            assertEquals(removed.id, repository.triggers.single { it.id == 11L }.triggerTarget)
            val untouched = repository.triggers.single { it.id == 12L }
            assertTrue(untouched.isEnabled)
            assertEquals(remaining.id, untouched.triggerTarget)
        }

    @Test
    fun remoteFilterSelectsOnlyMatchingTasksAndSurvivesRefreshCopyAndDelete() =
        runTest {
            val driveTask =
                Task(1).apply {
                    title = "Drive backup"
                    remoteId = "gdrive"
                    remotePath = "photos"
                    localPath = "/sdcard/photos"
                }
            val dropboxTask =
                Task(2).apply {
                    title = "Dropbox backup"
                    remoteId = "dropbox"
                    remotePath = "docs"
                    localPath = "/sdcard/docs"
                }
            val driveRemote = RemoteItem("gdrive", "drive")
            val dropboxRemote = RemoteItem("dropbox", "dropbox")
            val repository = FakeDataRepository(tasks = mutableListOf(driveTask, dropboxTask))
            val viewModel =
                TasksViewModel(
                    repository = repository,
                    loadRemotes = { listOf(driveRemote, dropboxRemote) },
                    initialRemoteFilterId = "gdrive",
                )

            viewModel.refresh()
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertTrue(loaded.hasRemoteFilter)
            assertEquals("gdrive", loaded.selectedRemoteId)
            assertEquals(driveRemote, loaded.selectedRemote)
            assertEquals(listOf(driveTask), loaded.filteredTasks)
            assertEquals(listOf(driveTask, dropboxTask), loaded.tasks)

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)
            assertEquals(listOf(driveTask), viewModel.state.value.filteredTasks)

            val copy = driveTask.duplicate(newId = 0).apply { title = "Drive copy" }
            viewModel.copyTask(copy)
            advanceUntilIdle()
            assertEquals(2, viewModel.state.value.filteredTasks.size)
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)

            viewModel.deleteTask(driveTask)
            advanceUntilIdle()
            assertEquals(
                listOf("gdrive"),
                viewModel.state.value.filteredTasks
                    .map { it.remoteId },
            )
            val remainingDriveTask =
                viewModel.state.value.filteredTasks
                    .single()
            viewModel.deleteTask(remainingDriveTask)
            advanceUntilIdle()
            assertNull(viewModel.state.value.remoteFilterId)
            assertEquals(listOf(dropboxTask), viewModel.state.value.filteredTasks)
        }

    @Test
    fun clearRemoteFilterAndSetRemoteFilterExposeAllTasksWhenCleared() =
        runTest {
            val driveTask = Task(1).apply { remoteId = "gdrive" }
            val dropboxTask = Task(2).apply { remoteId = "dropbox" }
            val repository = FakeDataRepository(tasks = mutableListOf(driveTask, dropboxTask))
            val viewModel = TasksViewModel(repository, loadRemotes = { emptyList() })
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.setRemoteFilter("dropbox")
            assertEquals(listOf(dropboxTask), viewModel.state.value.filteredTasks)
            assertEquals("dropbox", viewModel.state.value.selectedRemoteId)

            viewModel.clearRemoteFilter()
            assertNull(viewModel.state.value.remoteFilterId)
            assertEquals(listOf(driveTask, dropboxTask), viewModel.state.value.filteredTasks)
            assertFalse(viewModel.state.value.hasRemoteFilter)
        }

    @Test
    fun refreshClearsFilterWhenNoTaskMatchesTheRemote() =
        runTest {
            val dropboxTask = Task(2).apply { remoteId = "dropbox" }
            val repository = FakeDataRepository(tasks = mutableListOf(dropboxTask))
            val viewModel =
                TasksViewModel(
                    repository = repository,
                    loadRemotes = { listOf(RemoteItem("gdrive", "drive")) },
                    initialRemoteFilterId = "gdrive",
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertNull(viewModel.state.value.remoteFilterId)
            assertEquals(listOf(dropboxTask), viewModel.state.value.filteredTasks)
            assertFalse(viewModel.state.value.hasRemoteFilter)
        }
}
