package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TaskEditorSqliteConflictTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    @Test
    fun conflictUsesRealSqliteCasAndSurvivesFilterActionsUntilReload() =
        runBlocking {
            Dispatchers.setMain(Dispatchers.Unconfined)
            try {
                val repository = LocalDataRepository(context)
                val firstFilter = repository.createFilter(Filter(0).apply { title = "First" })
                val created = repository.createTask(incrementalTask(firstFilter.id))
                val viewModel =
                    TaskEditorViewModel(
                        repository,
                        created.id,
                        { listOf(RemoteItem("gdrive", "drive")) },
                    )
                awaitUntil { !viewModel.state.value.loading }
                updateToNewerAndPromote(repository, created.id)

                viewModel.setTitle("Stale title")
                viewModel.save()
                awaitUntil { viewModel.state.value.reloadRequired }
                assertConflictState(viewModel)
                assertEquals(
                    R.string.agent3_task_edit_conflict_reload,
                    (viewModel.effects.first() as TaskEditorViewModel.Effect.ValidationError).messageRes,
                )
                assertStoredNewerTask(repository, created.id)

                val secondFilter = repository.createFilter(Filter(0).apply { title = "Second" })
                viewModel.refreshFilters(selectFilterId = secondFilter.id)
                awaitUntil { viewModel.state.value.filterId == secondFilter.id }
                assertConflictState(viewModel)

                viewModel.deleteFilter(secondFilter.id)
                awaitUntil {
                    viewModel.state.value.filters
                        .none { it.id == secondFilter.id }
                }
                assertConflictState(viewModel)

                viewModel.reload()
                awaitUntil {
                    !viewModel.state.value.loading && !viewModel.state.value.reloadRequired
                }
                assertReloaded(viewModel)
            } finally {
                Dispatchers.resetMain()
            }
        }

    private fun incrementalTask(filterId: Long): Task =
        Task(0).apply {
            title = "Bisync"
            remoteId = "gdrive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "/local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
            this.filterId = filterId
        }

    private suspend fun updateToNewerAndPromote(
        repository: LocalDataRepository,
        taskId: Long,
    ) {
        val newer =
            repository.getTask(taskId)!!.duplicate().apply {
                localPath = "/local/newer"
            }
        repository.updateTask(newer)
        assertEquals(
            1,
            repository.updateTaskDirectionIfCurrent(
                expectedTask = repository.getTask(taskId)!!,
                newDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
            ),
        )
    }

    private fun assertConflictState(viewModel: TaskEditorViewModel) {
        assertFalse(viewModel.state.value.saving)
        assertTrue(viewModel.state.value.reloadRequired)
        assertEquals(
            R.string.agent3_task_edit_conflict_reload,
            viewModel.state.value.errorMessageRes,
        )
    }

    private suspend fun assertStoredNewerTask(
        repository: LocalDataRepository,
        taskId: Long,
    ) {
        val stored = repository.getTask(taskId)!!
        assertEquals("Bisync", stored.title)
        assertEquals("/local/newer", stored.localPath)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, stored.direction)
    }

    private fun assertReloaded(viewModel: TaskEditorViewModel) {
        assertNull(viewModel.state.value.errorMessageRes)
        assertEquals("/local/newer", viewModel.state.value.localPath)
        assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, viewModel.state.value.direction)
    }

    private suspend fun awaitUntil(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) {
                delay(10)
            }
        }
    }
}
