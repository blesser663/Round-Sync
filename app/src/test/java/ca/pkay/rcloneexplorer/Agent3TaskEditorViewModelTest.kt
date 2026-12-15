package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                    onFailFollowup = 9L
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
            assertEquals(9L, loaded.onFailFollowup)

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
