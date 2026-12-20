package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskEditingIntegrityRegressionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun photosTask(): Task =
        Task(7).apply {
            title = "Photos"
            remoteId = "gdrive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "/local/photos"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
        }

    @Test
    fun filterRefreshPublishesSameIdTitleAndRuleChanges() =
        runTest {
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7).apply { filterId = 12L }),
                    filters =
                        mutableListOf(
                            Filter(12).apply {
                                title = "Before"
                                setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
                            },
                        ),
                )
            val viewModel = TaskEditorViewModel(repository, 7L) { emptyList() }
            advanceUntilIdle()

            repository.updateFilter(
                Filter(12).apply {
                    title = "After"
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")))
                },
            )
            viewModel.onFilterSelectedFromEditor(12L)
            advanceUntilIdle()

            assertEquals(12L, viewModel.state.value.filterId)
            val selected =
                viewModel.state.value.filters
                    .single()
            assertEquals("After", selected.title)
            assertEquals(listOf("*.jpg"), selected.getFilters().map { it.filter })

            repository.updateFilter(
                Filter(12).apply {
                    title = "Again"
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.png")))
                },
            )
            viewModel.refreshFilters()
            advanceUntilIdle()

            val refreshed =
                viewModel.state.value.filters
                    .single()
            assertEquals("Again", refreshed.title)
            assertEquals(listOf("*.png"), refreshed.getFilters().map { it.filter })
        }

    @Test
    fun deletedFilterSaveFailsAndKeepsDraft() =
        runTest {
            val existing =
                Filter(12).apply {
                    title = "Before"
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
                }
            val repository = FakeDataRepository(filters = mutableListOf(existing))
            val viewModel = FilterViewModel(repository, 12L)
            advanceUntilIdle()

            viewModel.setTitle("After")
            viewModel.addEntry()
            viewModel.updateEntry(1, FilterEntry.FILTER_INCLUDE, "*.jpg")
            repository.filters.clear()
            viewModel.save()
            advanceUntilIdle()

            assertEquals(FilterViewModel.Effect.SaveFailed, viewModel.effects.first())
            assertFalse(viewModel.state.value.saving)
            assertEquals("After", viewModel.state.value.title)
            assertEquals(
                listOf("*.tmp", "*.jpg"),
                viewModel.state.value.entries
                    .map { it.filter },
            )
            assertTrue(repository.filters.isEmpty())
        }

    @Test
    fun filterSaveExceptionReportsFailureAndKeepsDraft() =
        runTest {
            val data = FakeDataRepository(filters = mutableListOf(Filter(12).apply { title = "Before" }))
            val repository =
                object : DataRepository by data {
                    override suspend fun updateFilter(filter: Filter): Int {
                        error("write failed")
                    }
                }
            val viewModel = FilterViewModel(repository, 12L)
            advanceUntilIdle()

            viewModel.setTitle("After")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(FilterViewModel.Effect.SaveFailed, viewModel.effects.first())
            assertFalse(viewModel.state.value.saving)
            assertEquals("After", viewModel.state.value.title)
            assertEquals("Before", data.getFilter(12L)!!.title)
        }

    @Test
    fun refreshDuringTaskCopyKeepsUniqueTaskIds() =
        runTest {
            val original = Task(7)
            val data = FakeDataRepository(tasks = mutableListOf(original))
            val release = CompletableDeferred<Unit>()
            val repository =
                object : DataRepository by data {
                    override suspend fun createTask(
                        task: Task,
                        withId: Boolean,
                    ): Task {
                        val result = data.createTask(task, withId)
                        release.await()
                        return result
                    }
                }
            val viewModel = TasksViewModel(repository)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.copyTask(original)
            advanceUntilIdle()
            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(
                listOf(7L, 8L),
                viewModel.state.value.tasks
                    .map { it.id },
            )

            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                data.tasks.map { it.id },
                viewModel.state.value.tasks
                    .map { it.id },
            )
            assertEquals(
                listOf(7L, 8L),
                viewModel.state.value.tasks
                    .map { it.id },
            )
        }

    @Test
    fun refreshSnapshotTakenBeforeCopyDoesNotDropCreatedTask() =
        runTest {
            val original = Task(7)
            val data = FakeDataRepository(tasks = mutableListOf(original))
            val snapshotGate = CompletableDeferred<Unit>()
            var gated = false
            val repository =
                object : DataRepository by data {
                    override suspend fun allTasks(): List<Task> {
                        val snapshot = data.allTasks()
                        if (!gated) {
                            gated = true
                            snapshotGate.await()
                        }
                        return snapshot
                    }
                }
            val viewModel = TasksViewModel(repository)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.copyTask(original)
            advanceUntilIdle()
            snapshotGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                listOf(7L, 8L),
                viewModel.state.value.tasks
                    .map { it.id },
            )
            assertEquals(listOf(7L, 8L), data.tasks.map { it.id })
        }

    @Test
    fun staleEditorPathEditKeepsConflictDraftAndDoesNotSwitchDirection() =
        runTest {
            val original = photosTask()
            val repository = FakeDataRepository(tasks = mutableListOf(original))
            val viewModel =
                TaskEditorViewModel(repository, 7L) {
                    listOf(RemoteItem("gdrive", "drive"))
                }
            advanceUntilIdle()

            repository.updateTask(
                original.duplicate().apply {
                    direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                },
            )
            viewModel.setRemotePath("new-photos")
            viewModel.save()
            advanceUntilIdle()

            val stored = repository.getTask(7L)!!
            assertEquals(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, stored.direction)
            assertEquals("photos", stored.remotePath)
            assertTrue(viewModel.state.value.reloadRequired)
            assertEquals("new-photos", viewModel.state.value.remotePath)
            assertEquals(
                R.string.agent3_task_edit_conflict_reload,
                viewModel.state.value.errorMessageRes,
            )
        }

    @Test
    fun deliberateEditorDirectionChangeStillApplies() =
        runTest {
            val original = photosTask()
            val repository = FakeDataRepository(tasks = mutableListOf(original))
            val viewModel =
                TaskEditorViewModel(repository, 7L) {
                    listOf(RemoteItem("gdrive", "drive"))
                }
            advanceUntilIdle()

            viewModel.setDirection(SyncDirectionObject.COPY_LOCAL_TO_REMOTE)
            viewModel.setRemotePath("new-photos")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(7L)!!
            assertEquals(SyncDirectionObject.COPY_LOCAL_TO_REMOTE, stored.direction)
            assertEquals("new-photos", stored.remotePath)
        }
}
