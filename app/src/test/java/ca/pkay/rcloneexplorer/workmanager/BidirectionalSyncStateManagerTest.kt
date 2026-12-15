package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BidirectionalSyncStateManagerTest {
    private class InMemoryStore : InitialSyncCompletionStore {
        val completed = mutableMapOf<Long, String>()

        private fun fingerprint(task: Task): String =
            listOf(
                task.remoteId,
                task.remoteType.toString(),
                task.remotePath,
                task.localPath,
                task.md5sum.toString(),
                task.filterId?.toString().orEmpty(),
                task.deleteExcluded.toString(),
            ).joinToString("\u0000")

        override fun markCompleted(task: Task) {
            completed[task.id] = fingerprint(task)
        }

        override fun isCompleted(task: Task): Boolean {
            if (completed[task.id] == fingerprint(task)) return true
            clear(task.id)
            return false
        }

        override fun clear(taskId: Long) {
            completed.remove(taskId)
        }
    }

    private fun initialTask(): Task =
        Task(42).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        }

    @Test
    fun successfulInitializationClearsPendingMarkerAfterDirectionUpdate() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val store = InMemoryStore()
            val manager = BidirectionalSyncStateManager(task, repository, store)

            val outcome = manager.persistCompletedTask(persistentTask = true)

            assertEquals(SyncDirectionTransition.Outcome.Transitioned, outcome)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, repository.getTask(42L)!!.direction)
            assertTrue(store.completed.isEmpty())
        }

    @Test
    fun persistenceFailureKeepsMarkerAndRecoveryRepairsWithoutRecreatingTask() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val unavailable =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        id: Long,
                        expectedDirection: Int,
                        newDirection: Int,
                    ): Int = error("database unavailable")
                }
            val store = InMemoryStore()
            val failingManager = BidirectionalSyncStateManager(task, unavailable, store)

            val failed = failingManager.persistCompletedTask(persistentTask = true)

            assertTrue(failed is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertTrue(store.isCompleted(task))

            // A later run repairs the stored direction before running incremental bisync.
            val repairedTask = task.duplicate()
            val recoveryManager = BidirectionalSyncStateManager(repairedTask, delegate, store)
            val recovered = recoveryManager.recoverPendingInitialization()

            assertEquals(SyncDirectionTransition.Outcome.Transitioned, recovered)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, repairedTask.direction)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, delegate.getTask(42L)!!.direction)
            assertTrue(store.completed.isEmpty())
        }

    @Test
    fun failedRecoveryKeepsMarkerAndDoesNotOverwriteConcurrentEdits() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val store = InMemoryStore()
            val unavailable =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        id: Long,
                        expectedDirection: Int,
                        newDirection: Int,
                    ): Int = error("database unavailable")
                }
            BidirectionalSyncStateManager(task, unavailable, store)
                .persistCompletedTask(persistentTask = true)
            val edited =
                task.duplicate().apply {
                    title = "Edited"
                    onSuccessFollowup = 77L
                }
            delegate.updateTask(edited)

            val failingRecovery =
                BidirectionalSyncStateManager(edited, unavailable, store)
                    .recoverPendingInitialization()

            assertTrue(failingRecovery is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals("Edited", delegate.getTask(42L)!!.title)
            assertEquals(77L, delegate.getTask(42L)!!.onSuccessFollowup)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, delegate.getTask(42L)!!.direction)
        }

    @Test
    fun deletedAndConcurrentlyRedirectedTasksDoNotTransitionOrRecreate() =
        runBlocking {
            val deleted = initialTask()
            val deletedRepository = FakeDataRepository(tasks = mutableListOf(deleted.duplicate()))
            val store = InMemoryStore()
            val deletedManager = BidirectionalSyncStateManager(deleted, deletedRepository, store)
            deletedRepository.deleteTask(42L)

            assertEquals(
                SyncDirectionTransition.Outcome.TaskDeleted,
                deletedManager.persistCompletedTask(persistentTask = true),
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, deleted.direction)
            assertTrue(deletedRepository.tasks.isEmpty())
            assertTrue(store.completed.isEmpty())

            val edited = initialTask()
            val editedRepository = FakeDataRepository(tasks = mutableListOf(edited.duplicate()))
            val concurrentDirection =
                edited.duplicate().apply { direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE }
            editedRepository.updateTask(concurrentDirection)
            val editedManager = BidirectionalSyncStateManager(edited, editedRepository, store)

            assertEquals(
                SyncDirectionTransition.Outcome.DirectionChanged,
                editedManager.persistCompletedTask(persistentTask = true),
            )
            assertEquals(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, edited.direction)
            assertEquals(
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                editedRepository.getTask(42L)!!.direction,
            )
            assertTrue(store.completed.isEmpty())
        }

    @Test
    fun nonInitialOrEphemeralRunsDoNotCreatePendingMarkerAndStaleMarkerIsIgnored() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val store = InMemoryStore()
            val ephemeralManager = BidirectionalSyncStateManager(task, repository, store)

            assertEquals(
                SyncDirectionTransition.Outcome.NotApplicable,
                ephemeralManager.persistCompletedTask(persistentTask = false),
            )
            assertFalse(store.isCompleted(task))

            store.markCompleted(task)
            val changedConfig =
                task.duplicate().apply {
                    localPath = "local/different"
                }
            val changedManager = BidirectionalSyncStateManager(changedConfig, repository, store)
            assertNull(changedManager.recoverPendingInitialization())
            assertTrue(store.completed.isEmpty())
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                repository.getTask(42L)!!.direction,
            )
        }
}
