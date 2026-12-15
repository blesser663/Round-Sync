package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskEditorSyncIdentityConflictTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun remotes() =
        listOf(
            RemoteItem("gdrive", "drive"),
            RemoteItem("dropbox", "dropbox"),
        )

    @Test
    fun staleEditorTitleSaveCannotOverwriteNewerIdentityOrPromotedDirection() =
        runTest {
            val repository = FakeDataRepository(tasks = mutableListOf(incrementalTask(18L, "photos", "/local/photos")))
            val viewModel = TaskEditorViewModel(repository, 18L, { remotes() })
            advanceUntilIdle()

            // Another writer changes the sync identity, then the worker promotes it.
            val newer =
                repository.getTask(18L)!!.duplicate().apply {
                    remotePath = "new-photos"
                    localPath = "/local/new-photos"
                }
            repository.updateTask(newer)
            assertEquals(
                1,
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = repository.getTask(18L)!!,
                    newDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
                ),
            )

            viewModel.setTitle("Stale title")
            viewModel.save()
            advanceUntilIdle()
            assertConflictWithoutFinished(viewModel)
            assertStoredNewerConfiguration(repository.getTask(18L)!!, "Bisync")

            // Retrying without reloading remains blocked and must not write.
            viewModel.setTitle("Still stale")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.agent3_task_edit_conflict_reload,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
            assertEquals("Bisync", repository.getTask(18L)!!.title)

            // Explicit reload discards the stale snapshot and loads newer values.
            viewModel.reload()
            advanceUntilIdle()
            assertReloadedNewerConfiguration(viewModel)

            viewModel.setTitle("Reloaded title")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = repository.getTask(18L)!!
            assertEquals("Reloaded title", saved.title)
            assertStoredNewerConfiguration(saved, "Reloaded title")
        }

    private fun incrementalTask(
        id: Long,
        remotePath: String,
        localPath: String,
    ): Task =
        Task(id).apply {
            title = "Bisync"
            remoteId = "gdrive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            this.remotePath = remotePath
            this.localPath = localPath
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        }

    private suspend fun assertConflictWithoutFinished(viewModel: TaskEditorViewModel) {
        assertFalse(viewModel.state.value.saving)
        assertTrue(viewModel.state.value.reloadRequired)
        assertEquals(
            R.string.agent3_task_edit_conflict_reload,
            viewModel.state.value.errorMessageRes,
        )
        assertEquals(
            R.string.agent3_task_edit_conflict_reload,
            (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
        )
        assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
    }

    private fun assertStoredNewerConfiguration(
        stored: Task,
        expectedTitle: String,
    ) {
        assertEquals(expectedTitle, stored.title)
        assertEquals("new-photos", stored.remotePath)
        assertEquals("/local/new-photos", stored.localPath)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, stored.direction)
    }

    private fun assertReloadedNewerConfiguration(viewModel: TaskEditorViewModel) {
        val reloaded = viewModel.state.value
        assertFalse(reloaded.loading)
        assertFalse(reloaded.reloadRequired)
        assertNull(reloaded.errorMessageRes)
        assertEquals("Bisync", reloaded.title)
        assertEquals("new-photos", reloaded.remotePath)
        assertEquals("/local/new-photos", reloaded.localPath)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, reloaded.direction)
    }

    @Test
    fun identityChangingEditorSaveConflictsWhenStoredIdentityChangedElsewhere() =
        runTest {
            val existing =
                Task(19L).apply {
                    title = "Bisync"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, 19L, { remotes() })
            advanceUntilIdle()

            val newer =
                existing.duplicate().apply {
                    localPath = "/local/other-writer"
                }
            repository.updateTask(newer)

            viewModel.setLocalPath("/local/stale-edit")
            viewModel.save()
            advanceUntilIdle()

            assertTrue(viewModel.state.value.reloadRequired)
            assertEquals(
                R.string.agent3_task_edit_conflict_reload,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
            val stored = repository.getTask(19L)!!
            assertEquals("/local/other-writer", stored.localPath)
            assertEquals("Bisync", stored.title)
        }

    @Test
    fun changingAnySyncIdentityFieldOnIncrementalTaskRequiresReinitialization() =
        runTest {
            val filter = Filter(5).apply { title = "Selected filter" }
            val mutations: List<Pair<String, (TaskEditorViewModel.UiState) -> TaskEditorViewModel.UiState>> =
                listOf(
                    "remoteId" to { state -> state.copy(remoteId = "dropbox") },
                    "remoteType" to { state ->
                        state.copy(
                            remotes = listOf(RemoteItem("gdrive", "dropbox")),
                        )
                    },
                    "remotePath" to { state -> state.copy(remotePath = "photos/changed") },
                    "localPath" to { state -> state.copy(localPath = "/local/changed") },
                    "md5sum" to { state -> state.copy(md5sum = true) },
                    "filterId" to { state -> state.copy(filterId = 5L) },
                    "deleteExcluded" to { state -> state.copy(deleteExcluded = true) },
                )
            mutations.forEachIndexed { index, (field, mutate) ->
                val id = 20L + index
                val existing =
                    Task(id).apply {
                        title = "Incremental"
                        remoteId = "gdrive"
                        remoteType = RemoteItem.GOOGLE_DRIVE
                        remotePath = "photos"
                        localPath = "/local/photos"
                        direction = SyncDirectionObject.SYNC_BIDIRECTIONAL
                    }
                val repository =
                    FakeDataRepository(
                        tasks = mutableListOf(existing),
                        filters = mutableListOf(filter),
                    )
                val viewModel = TaskEditorViewModel(repository, id, { remotes() })
                advanceUntilIdle()
                assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, viewModel.state.value.direction)

                viewModel.updateState(mutate)
                viewModel.save()
                advanceUntilIdle()

                assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
                val stored = repository.getTask(id)!!
                assertEquals(
                    "$field change must reinitialize bisync",
                    SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                    stored.direction,
                )
                assertEquals(
                    SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                    viewModel.state.value.direction,
                )
            }
        }
}
