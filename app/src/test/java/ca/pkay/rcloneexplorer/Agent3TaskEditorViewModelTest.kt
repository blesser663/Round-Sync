package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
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

class Agent3TaskEditorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class DeletingFilterRepository(
        private val delegate: FakeDataRepository,
    ) : ca.pkay.rcloneexplorer.data.DataRepository by delegate {
        override suspend fun deleteFilter(id: Long): Int {
            val removed = delegate.filters.removeAll { it.id == id }
            return if (removed) 1 else 0
        }
    }

    private class FailingRepository(
        val delegate: FakeDataRepository,
    ) : ca.pkay.rcloneexplorer.data.DataRepository by delegate {
        var failLoad = false
        var failCreate = false
        var failUpdate = false
        var failDeleteFilter = false
        var failAllFilters = false

        override suspend fun createTask(
            task: Task,
            withId: Boolean,
        ): Task {
            if (failCreate) error("database insert failed")
            return delegate.createTask(task, withId)
        }

        override suspend fun updateTask(task: Task) {
            if (failUpdate) error("database update failed")
            delegate.updateTask(task)
        }

        override suspend fun updateTaskPreservingDirection(task: Task): Int {
            if (failUpdate) error("database update failed")
            return delegate.updateTaskPreservingDirection(task)
        }

        override suspend fun updateTaskIfIdentityCurrent(
            task: Task,
            expectedIdentity: ca.pkay.rcloneexplorer.sync.TaskSyncIdentity,
        ): Int {
            if (failUpdate) error("database update failed")
            return delegate.updateTaskIfIdentityCurrent(task, expectedIdentity)
        }

        override suspend fun allTasks(): List<Task> {
            if (failLoad) error("database read failed")
            return delegate.allTasks()
        }

        override suspend fun allFilters(): List<Filter> {
            if (failAllFilters) error("filter read failed")
            return delegate.allFilters()
        }

        override suspend fun deleteFilter(id: Long): Int {
            if (failDeleteFilter) error("filter delete failed")
            return delegate.deleteFilter(id)
        }
    }

    private fun remotes() =
        listOf(
            RemoteItem("gdrive", "drive"),
            RemoteItem("dropbox", "dropbox"),
        )

    @Test
    fun createsTaskWithSelectedValuesAndValidatesPaths() =
        runTest {
            val repository = FakeDataRepository()
            val viewModel = TaskEditorViewModel(repository, 0L, { remotes() })
            advanceUntilIdle()
            val initial = viewModel.state.value
            assertFalse(initial.loading)
            assertEquals("gdrive", initial.remoteId)
            assertEquals(1, initial.direction)
            assertEquals(-1L, initial.onFailFollowup)

            viewModel.setTitle("Backup")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.task_data_validation_error_no_local_path,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )

            viewModel.setLocalPath("/sdcard/photos")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.task_data_validation_error_no_remote_path,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertTrue(repository.tasks.isEmpty())

            viewModel.setRemotePath("photos")
            viewModel.setDirection(3)
            viewModel.setMd5sum(true)
            viewModel.setWifiOnly(true)
            viewModel.setDeleteExcluded(true)
            viewModel.setFilterId(null)
            viewModel.setOnFailFollowup(42L)
            viewModel.setOnSuccessFollowup(-1L)
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = repository.tasks.single()
            assertEquals("Backup", saved.title)
            assertEquals("gdrive", saved.remoteId)
            assertEquals(RemoteItem.GOOGLE_DRIVE, saved.remoteType)
            assertEquals("photos", saved.remotePath)
            assertEquals("/sdcard/photos", saved.localPath)
            assertEquals(3, saved.direction)
            assertTrue(saved.md5sum)
            assertTrue(saved.wifionly)
            assertTrue(saved.deleteExcluded)
            assertEquals(42L, saved.onFailFollowup)
            assertEquals(-1L, saved.onSuccessFollowup)
        }

    @Test
    fun existingTaskLoadsUpdatesAndKeepsOriginalRemotePath() =
        runTest {
            val filter = Filter(5).apply { title = "Photos" }
            val existing =
                Task(9).apply {
                    title = "Existing"
                    remoteId = "dropbox"
                    remoteType = RemoteItem.DROPBOX
                    remotePath = "keep/path"
                    localPath = "/local"
                    direction = 2
                    filterId = 5
                    onFailFollowup = -1L
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(existing),
                    filters = mutableListOf(filter),
                )
            val viewModel = TaskEditorViewModel(repository, 9L, { remotes() })
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertTrue(loaded.existingTask)
            assertEquals("dropbox", loaded.remoteId)
            assertEquals("keep/path", loaded.remotePath)
            assertEquals(5L, loaded.filterId)
            assertEquals(-1L, loaded.onFailFollowup)

            viewModel.onRemoteSelected("dropbox")
            assertEquals("keep/path", viewModel.state.value.remotePath)
            viewModel.onRemoteSelected("gdrive")
            assertEquals("", viewModel.state.value.remotePath)
            viewModel.onRemoteSelected("dropbox")
            assertEquals("keep/path", viewModel.state.value.remotePath)

            viewModel.setRemotePath("updated/path")
            viewModel.setTitle("Updated")
            viewModel.setDirection(6)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val updated = repository.tasks.single()
            assertEquals(9L, updated.id)
            assertEquals("Updated", updated.title)
            assertEquals("updated/path", updated.remotePath)
            assertEquals(6, updated.direction)
            assertEquals(5L, updated.filterId)
        }

    @Test
    fun persistedBidirectionalDirectionsArePreservedWhenLoadedAndSaved() =
        runTest {
            for (direction in listOf(5, 6)) {
                val existing =
                    Task(12).apply {
                        title = "Bisync"
                        remoteId = "gdrive"
                        remoteType = RemoteItem.GOOGLE_DRIVE
                        remotePath = "photos"
                        localPath = "/local/photos"
                        this.direction = direction
                    }
                val repository = FakeDataRepository(tasks = mutableListOf(existing))
                val viewModel = TaskEditorViewModel(repository, 12L, { remotes() })
                advanceUntilIdle()
                assertEquals(direction, viewModel.state.value.direction)

                viewModel.save()
                advanceUntilIdle()
                assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
                assertEquals(direction, repository.tasks.single().direction)
            }
        }

    @Test
    fun savingUnrelatedEditAfterWorkerPromotesTaskPreservesPromotedDirection() =
        runTest {
            val existing =
                Task(13).apply {
                    title = "Bisync"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = 5
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val initialSnapshot = existing.duplicate()
            val viewModel = TaskEditorViewModel(repository, 13L, { remotes() })
            advanceUntilIdle()
            assertEquals(5, viewModel.state.value.direction)

            assertEquals(
                1,
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = initialSnapshot,
                    newDirection = 6,
                ),
            )
            assertEquals(6, repository.getTask(13L)!!.direction)

            viewModel.setTitle("Renamed during sync")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(13L)!!
            assertEquals("Renamed during sync", stored.title)
            assertEquals(6, stored.direction)
        }

    @Test
    fun savingUnrelatedEditBeforeWorkerPromotionStillAllowsDirectionTransition() =
        runTest {
            val existing =
                Task(14).apply {
                    title = "Bisync"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = 5
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val initialSnapshot = existing.duplicate()
            val viewModel = TaskEditorViewModel(repository, 14L, { remotes() })
            advanceUntilIdle()

            viewModel.setTitle("Renamed during sync")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val afterEditorSave = repository.getTask(14L)!!
            assertEquals("Renamed during sync", afterEditorSave.title)
            assertEquals(5, afterEditorSave.direction)

            assertEquals(
                1,
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = initialSnapshot,
                    newDirection = 6,
                ),
            )
            val afterSyncCompletion = repository.getTask(14L)!!
            assertEquals("Renamed during sync", afterSyncCompletion.title)
            assertEquals(6, afterSyncCompletion.direction)
        }

    @Test
    fun savingChangedSyncIdentityAfterWorkerPromotionRestoresInitialDirection() =
        runTest {
            val existing =
                Task(15).apply {
                    title = "Bisync"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = 5
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val initialSnapshot = existing.duplicate()
            val viewModel = TaskEditorViewModel(repository, 15L, { remotes() })
            advanceUntilIdle()

            assertEquals(
                1,
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = initialSnapshot,
                    newDirection = 6,
                ),
            )
            viewModel.setLocalPath("/local/other-photos")
            viewModel.save()
            advanceUntilIdle()

            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(15L)!!
            assertEquals("/local/other-photos", stored.localPath)
            assertEquals(5, stored.direction)
        }

    @Test
    fun consecutiveSavesAfterIdentityChangePreserveSubsequentWorkerPromotion() =
        runTest {
            val existing =
                Task(16).apply {
                    title = "Bisync"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = 5
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, 16L, { remotes() })
            advanceUntilIdle()

            viewModel.setLocalPath("/local/other-photos")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val afterIdentityChange = repository.getTask(16L)!!
            assertEquals("/local/other-photos", afterIdentityChange.localPath)
            assertEquals(5, afterIdentityChange.direction)

            assertEquals(
                1,
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = afterIdentityChange.duplicate(),
                    newDirection = 6,
                ),
            )
            viewModel.setTitle("Renamed after promotion")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val stored = repository.getTask(16L)!!
            assertEquals("Renamed after promotion", stored.title)
            assertEquals(6, stored.direction)
            assertEquals(6, viewModel.state.value.direction)
        }

    @Test
    fun preserveUpdateReturningZeroReportsFailureWithoutFinishedEffect() =
        runTest {
            val existing =
                Task(17).apply {
                    title = "Missing"
                    remoteId = "gdrive"
                    remoteType = RemoteItem.GOOGLE_DRIVE
                    remotePath = "photos"
                    localPath = "/local/photos"
                    direction = 5
                }
            val delegate = FakeDataRepository(tasks = mutableListOf(existing))
            val repository =
                object : ca.pkay.rcloneexplorer.data.DataRepository by delegate {
                    override suspend fun updateTaskPreservingDirection(task: Task): Int = 0
                }
            val viewModel = TaskEditorViewModel(repository, 17L, { remotes() })
            advanceUntilIdle()

            viewModel.setTitle("Changed")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertTrue(viewModel.state.value.reloadRequired)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertNull(withTimeoutOrNull(100) { viewModel.effects.first() })
            assertEquals("Missing", delegate.getTask(17L)!!.title)
        }

    @Test
    fun saveFailureClearsSavingReportsErrorAndRemainsRecoverable() =
        runTest {
            val failing = FailingRepository(FakeDataRepository())
            failing.failCreate = true
            val viewModel = TaskEditorViewModel(failing, 0L, { remotes() })
            advanceUntilIdle()
            viewModel.setLocalPath("/local")
            viewModel.setRemotePath("/remote")
            viewModel.setTitle("Backup")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
            )
            assertTrue(failing.delegate.tasks.isEmpty())

            failing.failCreate = false
            viewModel.save()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.saving)
            assertEquals(null, viewModel.state.value.errorMessageRes)
            assertEquals(TaskEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = failing.delegate.tasks.single()
            assertEquals("Backup", saved.title)
        }

    @Test
    fun updateFailureClearsSavingReportsErrorAndPreservesStoredTask() =
        runTest {
            val existing =
                Task(5).apply {
                    title = "Original"
                    remoteId = "gdrive"
                    remotePath = "/remote"
                    localPath = "/local"
                    direction = 2
                }
            val failing = FailingRepository(FakeDataRepository(tasks = mutableListOf(existing)))
            failing.failUpdate = true
            val viewModel = TaskEditorViewModel(failing, 5L, { remotes() })
            advanceUntilIdle()
            viewModel.setTitle("Changed")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertTrue(viewModel.effects.first() is TaskEditorViewModel.Effect.ValidationError)
            assertEquals("Original", failing.delegate.getTask(5L)!!.title)
        }

    @Test
    fun loadAndFilterFailuresLeaveEditorUsableWithErrorState() =
        runTest {
            val failingLoad = FailingRepository(FakeDataRepository())
            failingLoad.failLoad = true
            val failedEditor = TaskEditorViewModel(failingLoad, 0L, { remotes() })
            advanceUntilIdle()
            assertFalse(failedEditor.state.value.loading)
            assertEquals(R.string.operation_failed, failedEditor.state.value.errorMessageRes)
            assertTrue(failedEditor.effects.first() is TaskEditorViewModel.Effect.ValidationError)

            val filter = Filter(1).apply { title = "Keep" }
            val failingFilter =
                FailingRepository(FakeDataRepository(filters = mutableListOf(filter)))
            val editor = TaskEditorViewModel(failingFilter, 0L, { remotes() })
            advanceUntilIdle()

            failingFilter.failAllFilters = true
            editor.refreshFilters()
            advanceUntilIdle()
            assertEquals(R.string.operation_failed, editor.state.value.errorMessageRes)
            assertEquals(listOf(filter), editor.state.value.filters)
            assertTrue(editor.effects.first() is TaskEditorViewModel.Effect.ValidationError)

            failingFilter.failAllFilters = false
            failingFilter.failDeleteFilter = true
            editor.deleteFilter(1L)
            advanceUntilIdle()
            assertEquals(R.string.operation_failed, editor.state.value.errorMessageRes)
            assertEquals(listOf(filter), editor.state.value.filters)
            assertTrue(editor.effects.first() is TaskEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun filterRefreshDeleteAndEditorSelectionStayConsistent() =
        runTest {
            val first = Filter(1).apply { title = "First" }
            val second = Filter(2).apply { title = "Second" }
            val repository =
                DeletingFilterRepository(FakeDataRepository(filters = mutableListOf(first, second)))
            val viewModel = TaskEditorViewModel(repository, 0L, { remotes() })
            advanceUntilIdle()

            viewModel.onFilterSelectedFromEditor(2L)
            advanceUntilIdle()
            assertEquals(2L, viewModel.state.value.filterId)
            assertEquals(2, viewModel.state.value.filters.size)

            viewModel.deleteFilter(2L)
            advanceUntilIdle()
            assertEquals(null, viewModel.state.value.filterId)
            assertEquals(1, viewModel.state.value.filters.size)

            viewModel.deleteFilter(1L)
            advanceUntilIdle()
            assertTrue(
                viewModel.state.value.filters
                    .isEmpty(),
            )
            assertFalse(viewModel.state.value.loading)
        }

    @Test
    fun missingTaskEmitsNotFoundAndNoRemotesDisablesSaving() =
        runTest {
            val missing = TaskEditorViewModel(FakeDataRepository(), 99L, { remotes() })
            advanceUntilIdle()
            assertEquals(TaskEditorViewModel.Effect.NotFound, missing.effects.first())

            val noRemotesRepository = FakeDataRepository()
            val noRemotes = TaskEditorViewModel(noRemotesRepository, 0L, { emptyList() })
            advanceUntilIdle()
            noRemotes.setLocalPath("/local")
            noRemotes.setRemotePath("/remote")
            noRemotes.save()
            advanceUntilIdle()
            assertTrue(noRemotesRepository.tasks.isEmpty())
        }

    @Test
    fun missingRemoteAndStaleFollowupsNormalizeOnLoad() =
        runTest {
            val existing =
                Task(3).apply {
                    title = "Old"
                    remoteId = "deleted-remote"
                    remotePath = "old/path"
                    localPath = "/local"
                    onFailFollowup = 77L
                    onSuccessFollowup = 88L
                }
            val repository = FakeDataRepository(tasks = mutableListOf(existing))
            val viewModel = TaskEditorViewModel(repository, 3L, { remotes() })
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertEquals("gdrive", loaded.remoteId)
            assertEquals("", loaded.remotePath)
            assertEquals(-1L, loaded.onFailFollowup)
            assertEquals(-1L, loaded.onSuccessFollowup)
        }
}
