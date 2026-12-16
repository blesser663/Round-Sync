package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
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
    fun deletedTaskKeepsDraftAndBlocksRetryUntilExplicitReload() =
        runTest {
            val task = incrementalTask(19L, "photos", "/local/photos")
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            val viewModel = TaskEditorViewModel(repository, task.id, { remotes() })
            advanceUntilIdle()
            repository.deleteTask(task.id)
            viewModel.setTitle("Unsaved changes")
            viewModel.save()
            advanceUntilIdle()

            val missing = TaskEditorViewModel.Effect.ValidationError(R.string.taskactivity_task_not_found)
            assertEquals(missing, viewModel.effects.first())
            assertTrue(viewModel.state.value.reloadRequired)
            assertFalse(viewModel.state.value.saving)
            assertEquals("Unsaved changes", viewModel.state.value.title)

            viewModel.refreshFilters()
            advanceUntilIdle()
            viewModel.save()
            advanceUntilIdle()
            assertEquals(missing, viewModel.effects.first())
            assertEquals(R.string.taskactivity_task_not_found, viewModel.state.value.errorMessageRes)
            assertNull(repository.getTask(task.id))

            viewModel.reload()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.NotFound, viewModel.effects.first())
        }

    @Test
    fun identityChangedBackBeforeFailureRereadStillBlocksStaleRetryUntilReload() =
        runTest {
            val task = incrementalTask(23L, "photos", "/local/photos")
            val delegate = FakeDataRepository(tasks = mutableListOf(task))
            val repository =
                object : DataRepository by delegate {
                    override suspend fun updateTaskPreservingDirection(task: Task): Int {
                        val current = delegate.getTask(task.id)!!
                        delegate.updateTask(
                            current.duplicate().apply {
                                remotePath = "changed-away"
                            },
                        )
                        val updated = delegate.updateTaskPreservingDirection(task)
                        val bounced =
                            delegate.getTask(task.id)!!.duplicate().apply {
                                remotePath = task.remotePath
                                localPath = task.localPath
                                title = "Newer concurrent title"
                            }
                        delegate.updateTask(bounced)
                        return updated
                    }
                }
            val viewModel = TaskEditorViewModel(repository, task.id, { remotes() })
            advanceUntilIdle()

            viewModel.setTitle("Stale draft")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertTrue(viewModel.state.value.reloadRequired)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertEquals("Stale draft", viewModel.state.value.title)
            assertEquals("Newer concurrent title", delegate.getTask(task.id)!!.title)

            viewModel.setTitle("Stale retry")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.agent3_task_edit_conflict_reload,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertEquals("Stale retry", viewModel.state.value.title)
            assertEquals("Newer concurrent title", delegate.getTask(task.id)!!.title)

            viewModel.reload()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.reloadRequired)
            assertEquals("Newer concurrent title", viewModel.state.value.title)
        }

    @Test
    fun failureRereadAfterConditionalZeroStillBlocksRetryUntilReload() =
        runTest {
            val task = incrementalTask(24L, "photos", "/local/photos")
            val delegate = FakeDataRepository(tasks = mutableListOf(task))
            var failReread = false
            val repository =
                object : DataRepository by delegate {
                    override suspend fun updateTaskPreservingDirection(task: Task): Int {
                        failReread = true
                        return 0
                    }

                    override suspend fun getTask(id: Long): Task? {
                        if (failReread) {
                            failReread = false
                            error("simulated reread failure")
                        }
                        return delegate.getTask(id)
                    }
                }
            val viewModel = TaskEditorViewModel(repository, task.id, { remotes() })
            advanceUntilIdle()

            viewModel.setTitle("Stale draft")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertTrue(viewModel.state.value.reloadRequired)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertEquals("Stale draft", viewModel.state.value.title)

            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.agent3_task_edit_conflict_reload,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertEquals("Bisync", delegate.getTask(task.id)!!.title)

            viewModel.reload()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.reloadRequired)
            assertEquals("Bisync", viewModel.state.value.title)
        }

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

    private class DeletingFilterRepository(
        private val delegate: FakeDataRepository,
    ) : ca.pkay.rcloneexplorer.data.DataRepository by delegate {
        override suspend fun deleteFilter(id: Long): Int {
            val removed = delegate.filters.removeAll { it.id == id }
            return if (removed) 1 else 0
        }
    }

    private fun assertConflictState(viewModel: TaskEditorViewModel) {
        val state = viewModel.state.value
        assertFalse(state.loading)
        assertFalse(state.saving)
        assertTrue(state.reloadRequired)
        assertEquals(R.string.agent3_task_edit_conflict_reload, state.errorMessageRes)
    }

    @Test
    fun conflictStateSurvivesFiltersSettersAndBlockedSavesUntilExplicitReload() =
        runTest {
            val currentFilter = Filter(7).apply { title = "Current" }
            val otherFilter = Filter(8).apply { title = "Other" }
            val original =
                incrementalTask(31L, "photos", "/local/photos").apply {
                    filterId = currentFilter.id
                }
            val delegate =
                FakeDataRepository(
                    tasks = mutableListOf(original),
                    filters = mutableListOf(currentFilter, otherFilter),
                )
            val viewModel = TaskEditorViewModel(DeletingFilterRepository(delegate), 31L, { remotes() })
            advanceUntilIdle()
            triggerConflict(viewModel, delegate)
            assertConflictWithoutFinished(viewModel)

            verifyFilterActionsPreserveConflict(viewModel, delegate, otherFilter)
            applyEditorMutations(viewModel, currentFilter.id)
            assertConflictState(viewModel)
            viewModel.updateState { it.copy(reloadRequired = false, errorMessageRes = null) }
            assertConflictState(viewModel)

            assertBlockedSavePreservesNewerTask(viewModel, delegate)
            verifyReloadLoadsNewerTask(viewModel, currentFilter.id)
        }

    private suspend fun TestScope.triggerConflict(
        viewModel: TaskEditorViewModel,
        delegate: FakeDataRepository,
    ) {
        val newer =
            delegate.getTask(31L)!!.duplicate().apply {
                localPath = "/local/newer"
            }
        delegate.updateTask(newer)
        viewModel.setTitle("Stale")
        viewModel.save()
        advanceUntilIdle()
    }

    private suspend fun TestScope.verifyFilterActionsPreserveConflict(
        viewModel: TaskEditorViewModel,
        delegate: FakeDataRepository,
        otherFilter: Filter,
    ) {
        viewModel.refreshFilters(selectFilterId = otherFilter.id)
        advanceUntilIdle()
        assertConflictState(viewModel)
        assertEquals(otherFilter.id, viewModel.state.value.filterId)
        viewModel.deleteFilter(otherFilter.id)
        advanceUntilIdle()
        assertConflictState(viewModel)
        assertTrue(delegate.filters.none { it.id == otherFilter.id })
        assertNull(viewModel.state.value.filterId)
    }

    private fun applyEditorMutations(
        viewModel: TaskEditorViewModel,
        filterId: Long,
    ) {
        viewModel.onRemoteSelected("dropbox")
        viewModel.setRemotePath("remote/changed")
        viewModel.setTitle("Still editing")
        viewModel.setLocalPath("/local/changed")
        viewModel.setDirection(6)
        viewModel.setMd5sum(true)
        viewModel.setWifiOnly(true)
        viewModel.setDeleteExcluded(true)
        viewModel.setFilterId(filterId)
        viewModel.setOnFailFollowup(1L)
        viewModel.setOnSuccessFollowup(2L)
    }

    private suspend fun TestScope.assertBlockedSavePreservesNewerTask(
        viewModel: TaskEditorViewModel,
        delegate: FakeDataRepository,
    ) {
        viewModel.save()
        advanceUntilIdle()
        assertEquals(
            R.string.agent3_task_edit_conflict_reload,
            (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
        )
        assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
        assertEquals("Bisync", delegate.getTask(31L)!!.title)
        assertEquals("/local/newer", delegate.getTask(31L)!!.localPath)
    }

    private suspend fun TestScope.verifyReloadLoadsNewerTask(
        viewModel: TaskEditorViewModel,
        filterId: Long,
    ) {
        viewModel.reload()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.reloadRequired)
        assertNull(viewModel.state.value.errorMessageRes)
        assertEquals("/local/newer", viewModel.state.value.localPath)
        assertEquals(filterId, viewModel.state.value.filterId)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, viewModel.state.value.direction)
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
