package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SyncWorkerPersistenceCoordinatorTest {
    private class FakeStore(
        var completed: Boolean = false,
        var clearResult: Boolean = true,
        var markResult: Boolean = true,
    ) : InitialSyncCompletionStore {
        var markCalls = 0
        val cleared = mutableListOf<Long>()

        override fun markCompleted(task: Task): Boolean {
            markCalls++
            return markResult
        }

        override fun isCompleted(task: Task): Boolean = completed

        override fun clear(taskId: Long): Boolean {
            cleared += taskId
            return clearResult
        }
    }

    private class FakeEnvironment(
        var currentTask: Task,
        var persistent: Boolean = true,
        var repository: DataRepository = FakeDataRepository(),
        var store: InitialSyncCompletionStore = FakeStore(),
    ) : SyncPersistenceEnvironment {
        override fun task(): Task = currentTask

        override fun isPersistentTask(): Boolean = persistent

        override fun repository(): DataRepository = repository

        override fun initialSyncStore(): InitialSyncCompletionStore = store
    }

    private class RecordingLogging : SyncPersistenceLogging {
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<Pair<String, Throwable>>()

        override fun warning(message: String) {
            warnings += message
        }

        override fun error(
            message: String,
            cause: Throwable,
        ) {
            errors += message to cause
        }
    }

    private fun initialTask(): Task =
        Task(42L).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        }

    @Before
    fun clearRecoveryGuard() {
        InitializationRecoveryGuard().forget(42L)
    }

    @Test
    fun nonPersistentTaskSkipsRecoveryAndPersistence() =
        runBlocking {
            val store = FakeStore(completed = true)
            val environment =
                FakeEnvironment(
                    currentTask = initialTask(),
                    persistent = false,
                    repository = FakeDataRepository(),
                    store = store,
                )
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            assertNull(coordinator.recoverPendingInitialization())
            assertTrue(coordinator.persistCompletedBidirectionalTask())
            assertEquals(0, store.markCalls)
            assertTrue(store.cleared.isEmpty())
            assertTrue(logging.warnings.isEmpty())
            assertTrue(logging.errors.isEmpty())
        }

    @Test
    fun deletedTaskDuringRecoveryReportsTaskDeleted() =
        runBlocking {
            val task = initialTask()
            val store = FakeStore(completed = true)
            val environment =
                FakeEnvironment(
                    currentTask = task,
                    repository = FakeDataRepository(),
                    store = store,
                )
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            val failure = coordinator.recoverPendingInitialization()

            assertEquals(SyncWorker.FailureReason.TASK_DELETED, failure)
            assertTrue(logging.warnings.isEmpty())
            assertTrue(logging.errors.isEmpty())
        }

    @Test
    fun changedSyncIdentityDuringRecoveryWarnsAndFailsPersistence() =
        runBlocking {
            val task = initialTask()
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task.duplicate().apply { remotePath = "changed" }),
                )
            val store = FakeStore(completed = true)
            val environment =
                FakeEnvironment(currentTask = task, repository = repository, store = store)
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            val failure = coordinator.recoverPendingInitialization()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, failure)
            assertEquals(
                listOf("Task changed while resolving pending bidirectional initialization"),
                logging.warnings,
            )
            assertTrue(logging.errors.isEmpty())
        }

    @Test
    fun recoveryPersistenceFailureLogsErrorAndReportsFailure() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val repository =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        expectedTask: Task,
                        newDirection: Int,
                    ): Int = error("database unavailable")
                }
            val environment =
                FakeEnvironment(
                    currentTask = task,
                    repository = repository,
                    store = FakeStore(completed = true),
                )
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            val failure = coordinator.recoverPendingInitialization()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, failure)
            assertEquals(1, logging.errors.size)
            assertEquals(
                "Could not resolve completed bidirectional initialization",
                logging.errors.single().first,
            )
            assertEquals(
                "database unavailable",
                logging.errors
                    .single()
                    .second
                    .message,
            )
        }

    @Test
    fun successfulPersistenceTransitionsTaskAndClearsMarker() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val store = FakeStore()
            val environment =
                FakeEnvironment(currentTask = task, repository = repository, store = store)
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            assertTrue(coordinator.persistCompletedBidirectionalTask())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                repository
                    .getTask(42L)!!
                    .direction,
            )
            assertEquals(1, store.markCalls)
            assertEquals(listOf(42L), store.cleared)
            assertTrue(logging.errors.isEmpty())
        }

    @Test
    fun persistenceFailureLogsErrorAndReturnsFalse() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val repository =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        expectedTask: Task,
                        newDirection: Int,
                    ): Int = error("database unavailable")
                }
            val environment =
                FakeEnvironment(
                    currentTask = task,
                    repository = repository,
                    store = FakeStore(),
                )
            val logging = RecordingLogging()
            val coordinator = SyncPersistenceCoordinator(environment, logging)

            assertFalse(coordinator.persistCompletedBidirectionalTask())
            assertEquals(1, logging.errors.size)
            assertEquals(
                "Could not persist completed bidirectional sync direction",
                logging.errors.single().first,
            )
            assertEquals(
                "database unavailable",
                logging.errors
                    .single()
                    .second
                    .message,
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
        }

    @Test
    fun clearPendingInitializationWarnsWhenMarkerCannotBeCleared() {
        val store = FakeStore(clearResult = false)
        val environment = FakeEnvironment(currentTask = initialTask(), store = store)
        val logging = RecordingLogging()
        val coordinator = SyncPersistenceCoordinator(environment, logging)

        coordinator.clearPendingInitialization(42L, "Could not clear marker")

        assertEquals(listOf("Could not clear marker"), logging.warnings)
        store.clearResult = true
        coordinator.clearPendingInitialization(42L, "ignored")
        assertEquals(listOf("Could not clear marker"), logging.warnings)
    }
}
