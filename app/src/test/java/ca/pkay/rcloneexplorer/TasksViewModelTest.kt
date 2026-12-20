package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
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
    fun refreshPublishesSameIdTaskEditsAndAliasOnlyChanges() =
        runTest {
            val repository = FakeDataRepository(tasks = mutableListOf(Task(1).apply { title = "Before" }))
            var alias = "Original"
            val model =
                TasksViewModel(
                    repository = repository,
                    initialRemoteFilterId = "drive",
                    loadRemotes = { listOf(RemoteItem("drive", "drive").apply { displayName = alias }) },
                )
            model.refresh()
            advanceUntilIdle()
            val first = model.state.value
            assertEquals("Original", first.selectedRemote?.displayName)

            repository.updateTask(Task(1).apply { title = "After" })
            model.refresh()
            advanceUntilIdle()
            val edited = model.state.value
            assertTrue(edited.revision > first.revision)
            assertEquals("After", edited.tasks.single().title)

            alias = "Renamed"
            model.refresh()
            advanceUntilIdle()
            val renamed = model.state.value
            assertTrue(renamed.revision > edited.revision)
            assertEquals("Renamed", renamed.selectedRemote?.displayName)
            assertEquals("drive", renamed.remoteFilterId)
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
            val afterRefresh = viewModel.state.value.revision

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
            val afterCopy = viewModel.state.value.revision
            assertTrue(afterCopy > afterRefresh)

            viewModel.deleteTask(original)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.revision > afterCopy)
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
            assertEquals(Trigger.TRIGGER_ID_DOESNTEXIST, disabled.triggerTarget)
            assertFalse(repository.triggers.single { it.id == 11L }.isEnabled)
            assertEquals(
                Trigger.TRIGGER_ID_DOESNTEXIST,
                repository.triggers.single { it.id == 11L }.triggerTarget,
            )
            val untouched = repository.triggers.single { it.id == 12L }
            assertTrue(untouched.isEnabled)
            assertEquals(remaining.id, untouched.triggerTarget)
        }

    @Test
    fun deletingTaskLeavesTriggerRetargetedBeforeDeleteCommitEnabled() =
        runTest {
            val removed = Task(1).apply { title = "Removed" }
            val remaining = Task(2).apply { title = "Remaining" }
            val trigger =
                Trigger(10).apply {
                    title = "Retargeted"
                    isEnabled = true
                    triggerTarget = removed.id
                }
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(removed, remaining),
                    triggers = mutableListOf(trigger),
                )
            val repository =
                object : DataRepository by data {
                    override suspend fun deleteTaskAndDetachTriggers(id: Long): List<Trigger> {
                        data.updateTrigger(
                            trigger.duplicate().apply {
                                triggerTarget = remaining.id
                                isEnabled = true
                            },
                        )
                        return data.deleteTaskAndDetachTriggers(id)
                    }
                }
            val scheduler = FakeScheduler()
            val viewModel = TasksViewModel(repository, scheduler)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.deleteTask(removed)
            advanceUntilIdle()

            val stored = data.getTrigger(10L)!!
            assertTrue(stored.isEnabled)
            assertEquals(remaining.id, stored.triggerTarget)
            assertTrue(scheduler.cancelledIds.isEmpty())
        }

    @Test
    fun deletingTaskReconcilesOnlyDetachedTriggersWithoutDisablingRetarget() =
        runTest {
            val removed = Task(1).apply { title = "Removed" }
            val remaining = Task(2).apply { title = "Remaining" }
            val trigger =
                Trigger(10).apply {
                    title = "Detached"
                    isEnabled = true
                    triggerTarget = removed.id
                }
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(removed, remaining),
                    triggers = mutableListOf(trigger),
                )
            val repository =
                object : DataRepository by data {
                    override suspend fun deleteTaskAndDetachTriggers(id: Long): List<Trigger> {
                        val detached = data.deleteTaskAndDetachTriggers(id)
                        data.updateTrigger(
                            trigger.duplicate().apply {
                                triggerTarget = remaining.id
                                isEnabled = true
                            },
                        )
                        return detached
                    }
                }
            val conditionalCancels = mutableListOf<Long>()
            val unconditionalCancels = mutableListOf<Long>()
            val scheduler =
                object : TriggerScheduler {
                    override suspend fun queueTrigger() = Unit

                    override suspend fun queueSingleTrigger(trigger: Trigger) = Unit

                    override fun cancelTrigger(triggerId: Long) {
                        unconditionalCancels += triggerId
                    }

                    override suspend fun cancelTriggerIfStillDetached(triggerId: Long) {
                        conditionalCancels += triggerId
                    }
                }
            val viewModel = TasksViewModel(repository, scheduler)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.deleteTask(removed)
            advanceUntilIdle()

            assertEquals(listOf(10L), conditionalCancels)
            assertTrue(unconditionalCancels.isEmpty())
            val stored = data.getTrigger(10L)!!
            assertTrue(stored.isEnabled)
            assertEquals(remaining.id, stored.triggerTarget)
        }

    private data class RemoteFilterFixture(
        val driveTask: Task,
        val dropboxTask: Task,
        val driveRemote: RemoteItem,
        val viewModel: TasksViewModel,
    )

    private fun remoteFilterFixture(): RemoteFilterFixture {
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
        return RemoteFilterFixture(
            driveTask = driveTask,
            dropboxTask = dropboxTask,
            driveRemote = driveRemote,
            viewModel = viewModel,
        )
    }

    @Test
    fun remoteFilterSelectsMatchingTasksAndSurvivesRefreshAndCopy() =
        runTest {
            val fixture = remoteFilterFixture()
            val viewModel = fixture.viewModel

            viewModel.refresh()
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertTrue(loaded.hasRemoteFilter)
            assertEquals("gdrive", loaded.selectedRemoteId)
            assertEquals(fixture.driveRemote, loaded.selectedRemote)
            assertEquals(listOf(fixture.driveTask), loaded.filteredTasks)
            assertEquals(listOf(fixture.driveTask, fixture.dropboxTask), loaded.tasks)

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)
            assertEquals(listOf(fixture.driveTask), viewModel.state.value.filteredTasks)

            val copy = fixture.driveTask.duplicate(newId = 0).apply { title = "Drive copy" }
            viewModel.copyTask(copy)
            advanceUntilIdle()
            assertEquals(2, viewModel.state.value.filteredTasks.size)
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)
        }

    @Test
    fun remoteFilterStaysSelectedWhenFilteredTasksAreDeleted() =
        runTest {
            val fixture = remoteFilterFixture()
            val viewModel = fixture.viewModel
            viewModel.refresh()
            advanceUntilIdle()

            val copy = fixture.driveTask.duplicate(newId = 0).apply { title = "Drive copy" }
            viewModel.copyTask(copy)
            advanceUntilIdle()

            viewModel.deleteTask(fixture.driveTask)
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
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)
            assertTrue(viewModel.state.value.hasRemoteFilter)
            assertTrue(
                viewModel.state.value.filteredTasks
                    .isEmpty(),
            )
            assertEquals(listOf(fixture.dropboxTask), viewModel.state.value.tasks)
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
    fun refreshKeepsFilterWhenNoTaskMatchesTheRemote() =
        runTest {
            val dropboxTask = Task(2).apply { remoteId = "dropbox" }
            val driveRemote = RemoteItem("gdrive", "drive")
            val repository = FakeDataRepository(tasks = mutableListOf(dropboxTask))
            val viewModel =
                TasksViewModel(
                    repository = repository,
                    loadRemotes = { listOf(driveRemote) },
                    initialRemoteFilterId = "gdrive",
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals("gdrive", viewModel.state.value.remoteFilterId)
            assertEquals(driveRemote, viewModel.state.value.selectedRemote)
            assertTrue(viewModel.state.value.hasRemoteFilter)
            assertTrue(
                viewModel.state.value.filteredTasks
                    .isEmpty(),
            )
            assertEquals(listOf(dropboxTask), viewModel.state.value.tasks)
        }

    @Test
    fun refreshReplacesStaleRemotesWhenRepositoryReturnsEmpty() =
        runTest {
            val remote = RemoteItem("gdrive", "drive")
            var loads = 0
            val task = Task(1).apply { remoteId = "gdrive" }
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            val viewModel =
                TasksViewModel(
                    repository = repository,
                    loadRemotes = {
                        loads += 1
                        if (loads == 1) listOf(remote) else emptyList()
                    },
                )

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(listOf(remote), viewModel.state.value.remotes)

            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(
                viewModel.state.value.remotes
                    .isEmpty(),
            )
        }
}
