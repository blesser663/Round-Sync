package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskEditorReviewFindingsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun remotes() =
        listOf(
            RemoteItem("gdrive", "drive"),
            RemoteItem("dropbox", "dropbox"),
        )

    /** Mirrors SQLite ON DELETE SET NULL so unsafe deletion is observable. */
    private class CascadingFilterRepository(
        private val delegate: FakeDataRepository,
    ) : DataRepository by delegate {
        var deleteCalls = 0

        override suspend fun deleteFilter(id: Long): Int {
            deleteCalls++
            val removed = delegate.filters.removeAll { it.id == id }
            if (removed) {
                delegate.tasks.replaceAll { task ->
                    if (task.filterId == id) {
                        task.duplicate().apply { filterId = null }
                    } else {
                        task
                    }
                }
            }
            return if (removed) 1 else 0
        }
    }

    private fun baseTask(
        id: Long,
        title: String,
        remotePath: String = "remote",
        localPath: String = "local",
    ): Task =
        Task(id).apply {
            this.title = title
            remoteId = "gdrive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            this.remotePath = remotePath
            this.localPath = localPath
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
        }

    @Test
    fun switchingRemotesKeepsEachPickedPathWithItsOwnRemote() =
        runTest {
            val existing = baseTask(9L, "Existing", remotePath = "gdrive/path")
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, 9L, { remotes() })
            advanceUntilIdle()
            assertEquals("gdrive", viewModel.state.value.remoteId)
            assertEquals("gdrive/path", viewModel.state.value.remotePath)

            viewModel.onRemoteSelected("dropbox")
            assertEquals("", viewModel.state.value.remotePath)
            viewModel.setRemotePath("dropbox/path")
            assertEquals("dropbox/path", viewModel.state.value.remotePath)

            viewModel.onRemoteSelected("gdrive")
            assertEquals("gdrive", viewModel.state.value.remoteId)
            assertEquals("gdrive/path", viewModel.state.value.remotePath)

            viewModel.onRemoteSelected("dropbox")
            assertEquals("dropbox/path", viewModel.state.value.remotePath)
        }

    @Test
    fun deletingFilterUsedByDependentTaskIsRejectedAndLeavesTaskAndFilterUntouched() =
        runTest {
            val filter = Filter(3L).apply { title = "Photos" }
            val dependent = baseTask(1L, "Dependent").apply { filterId = filter.id }
            val delegate =
                FakeDataRepository(
                    tasks = mutableListOf(dependent),
                    filters = mutableListOf(filter),
                )
            val repository = CascadingFilterRepository(delegate)
            val viewModel = TaskEditorViewModel(repository, 0L, { remotes() })
            advanceUntilIdle()

            viewModel.deleteFilter(filter.id)
            advanceUntilIdle()

            assertTrue(delegate.filters.any { it.id == filter.id })
            assertEquals(filter.id, delegate.getTask(dependent.id)!!.filterId)
            val currentState = viewModel.state.value
            val filterIds = currentState.filters.map { it.id }
            assertEquals(listOf(filter.id), filterIds)
            val effect = withTimeoutOrNull(1_000) { viewModel.effects.first() }
            assertTrue(effect is TaskEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun deletingFilterRejectedByRepositoryKeepsEditorSelectionAndFilter() =
        runTest {
            val filter = Filter(4L).apply { title = "Draft filter" }
            val delegate = FakeDataRepository(filters = mutableListOf(filter))
            val viewModel = TaskEditorViewModel(delegate, 0L, { remotes() })
            advanceUntilIdle()
            viewModel.setFilterId(filter.id)
            assertEquals(filter.id, viewModel.state.value.filterId)

            viewModel.deleteFilter(filter.id)
            advanceUntilIdle()

            assertTrue(delegate.filters.any { it.id == filter.id })
            assertEquals(filter.id, viewModel.state.value.filterId)
            val currentState = viewModel.state.value
            val filterIds = currentState.filters.map { it.id }
            assertTrue(filter.id in filterIds)
            val effect = withTimeoutOrNull(1_000) { viewModel.effects.first() }
            assertTrue(effect is TaskEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun pickerResultRemoteMustMatchActiveOrRestoredPickerRemote() {
        assertEquals(
            "gdrive",
            TaskActivity.resolvePickerResultRemote("gdrive", "gdrive", null),
        )
        assertNull(
            "A late result from a previous picker must be rejected for a new picker",
            TaskActivity.resolvePickerResultRemote("gdrive", "dropbox", "dropbox"),
        )
        assertEquals(
            "dropbox",
            TaskActivity.resolvePickerResultRemote("dropbox", null, "dropbox"),
        )
        assertNull(
            "A result with no active picker remote must not be attributed",
            TaskActivity.resolvePickerResultRemote("dropbox", null, null),
        )
        assertEquals(
            "Backward-compatible results without a source remote use the active picker",
            "gdrive",
            TaskActivity.resolvePickerResultRemote(null, null, "gdrive"),
        )
    }

    @Test
    fun latePickerResultFromAnotherRemoteIsRejected() =
        runTest {
            val existing = baseTask(9L, "Existing", remotePath = "gdrive/path")
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, 9L, { remotes() })
            advanceUntilIdle()

            viewModel.onRemoteSelected("dropbox")
            viewModel.setRemotePath("dropbox/current")
            assertEquals("dropbox/current", viewModel.state.value.remotePath)

            viewModel.applyRemotePickerResult("gdrive", "gdrive/stale")
            assertEquals("dropbox/current", viewModel.state.value.remotePath)

            viewModel.onRemoteSelected("gdrive")
            assertEquals(
                "Stale late result must not overwrite the remote's own path",
                "gdrive/path",
                viewModel.state.value.remotePath,
            )

            viewModel.applyRemotePickerResult("gdrive", "gdrive/fresh")
            assertEquals("gdrive/fresh", viewModel.state.value.remotePath)
        }

    @Test
    fun inPlaceFilterRuleEditResetsIncrementalBisyncDirectionOnSave() =
        runTest {
            val filter =
                Filter(5L).apply {
                    title = "Rules"
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
                }
            val existing =
                baseTask(11L, "Bisync", remotePath = "photos", localPath = "/photos").apply {
                    direction = SyncDirectionObject.SYNC_BIDIRECTIONAL
                    filterId = filter.id
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(existing),
                    filters = mutableListOf(filter),
                )
            val viewModel = TaskEditorViewModel(repository, existing.id, { remotes() })
            advanceUntilIdle()
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, viewModel.state.value.direction)

            repository.filters[0] =
                filter.duplicate().apply {
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.bak")))
                }
            viewModel.setTitle("Renamed")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(existing.id)!!
            assertEquals("Renamed", stored.title)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, stored.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                viewModel.state.value.direction,
            )
        }

    @Test
    fun selfFollowupCycleIsRejectedOnSave() =
        runTest {
            val task = baseTask(1L, "Loop")
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            val viewModel = TaskEditorViewModel(repository, task.id, { remotes() })
            advanceUntilIdle()

            viewModel.setOnSuccessFollowup(task.id)
            viewModel.setTitle("Changed")
            viewModel.save()
            advanceUntilIdle()

            assertEquals("Loop", repository.getTask(task.id)!!.title)
            assertEquals(task.id, viewModel.state.value.onSuccessFollowup)
            val effect = withTimeoutOrNull(1_000) { viewModel.effects.first() }
            assertTrue(effect is TaskEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun mixedSuccessAndFailureFollowupCycleIsRejectedOnSave() =
        runTest {
            val first =
                baseTask(1L, "First").apply {
                    onSuccessFollowup = 2L
                }
            val second = baseTask(2L, "Second")
            val repository = FakeDataRepository(tasks = mutableListOf(first, second))
            val viewModel = TaskEditorViewModel(repository, second.id, { remotes() })
            advanceUntilIdle()

            viewModel.setOnFailFollowup(first.id)
            viewModel.setTitle("Changed")
            viewModel.save()
            advanceUntilIdle()

            assertEquals("Second", repository.getTask(second.id)!!.title)
            assertEquals(first.id, viewModel.state.value.onFailFollowup)
            val effect = withTimeoutOrNull(1_000) { viewModel.effects.first() }
            assertTrue(effect is TaskEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun validFollowupChainStillSaves() =
        runTest {
            val first = baseTask(1L, "First").apply { onSuccessFollowup = 2L }
            val second = baseTask(2L, "Second")
            val third = baseTask(3L, "Third")
            val repository = FakeDataRepository(tasks = mutableListOf(first, second, third))
            val viewModel = TaskEditorViewModel(repository, second.id, { remotes() })
            advanceUntilIdle()

            viewModel.setOnSuccessFollowup(third.id)
            viewModel.setTitle("Second updated")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(second.id)!!
            assertEquals("Second updated", stored.title)
            assertEquals(third.id, stored.onSuccessFollowup)
        }
}
