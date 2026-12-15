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
import org.junit.Before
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

        override fun markCompleted(task: Task): Boolean {
            completed[task.id] = fingerprint(task)
            return true
        }

        override fun isCompleted(task: Task): Boolean {
            if (completed[task.id] == fingerprint(task)) return true
            clear(task.id)
            return false
        }

        override fun clear(taskId: Long): Boolean {
            completed.remove(taskId)
            return true
        }
    }

    @Before
    fun clearRecoveryGuard() {
        InitializationRecoveryGuard().forget(42L)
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
                        expectedTask: Task,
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
                        expectedTask: Task,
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

    @Test
    fun failedMarkerCommitStillTransitionsDirectionAndSurfacesFailureWithoutRepeatingInit() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val delegateStore = InMemoryStore()
            val store =
                object : InitialSyncCompletionStore by delegateStore {
                    override fun markCompleted(task: Task): Boolean = false
                }
            val manager = BidirectionalSyncStateManager(task, repository, store)

            val outcome = manager.persistCompletedTask(persistentTask = true)

            assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            val stored = repository.getTask(42L)!!
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, stored.direction)
            assertTrue(delegateStore.completed.isEmpty())

            // The authoritative direction is already incremental, so a later run
            // can proceed normally instead of repeating the destructive resync.
            val nextRunTask = stored.duplicate()
            assertNull(
                BidirectionalSyncStateManager(nextRunTask, repository, store)
                    .recoverPendingInitialization(),
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, nextRunTask.direction)
            assertTrue(delegateStore.completed.isEmpty())
        }

    @Test
    fun failedMarkerCommitAndDirectionFailureReportsPersistenceFailure() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val unavailable =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        expectedTask: Task,
                        newDirection: Int,
                    ): Int = error("database unavailable")
                }
            val store =
                object : InitialSyncCompletionStore {
                    override fun markCompleted(task: Task): Boolean = false

                    override fun isCompleted(task: Task): Boolean = false

                    override fun clear(taskId: Long): Boolean = true
                }

            val outcome =
                BidirectionalSyncStateManager(task, unavailable, store)
                    .persistCompletedTask(persistentTask = true)

            val failure = outcome as SyncDirectionTransition.Outcome.PersistenceFailed
            assertTrue(failure.cause.message!!.contains("marker"))
            assertEquals(1, failure.cause.suppressed.size)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                delegate.getTask(42L)!!.direction,
            )

            // If both durable stores still fail on the next run, recovery fails
            // explicitly instead of silently repeating destructive --resync.
            val failingRecovery =
                BidirectionalSyncStateManager(task.duplicate(), unavailable, store)
                    .recoverPendingInitialization()
            assertTrue(failingRecovery is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                delegate.getTask(42L)!!.direction,
            )

            val repairedTask = task.duplicate()
            val repaired =
                BidirectionalSyncStateManager(repairedTask, delegate, store)
                    .recoverPendingInitialization()
            assertEquals(SyncDirectionTransition.Outcome.Transitioned, repaired)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, repairedTask.direction)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, delegate.getTask(42L)!!.direction)
        }

    @Test
    fun recoveryGuardIsPersistedBeforeAttemptingDatabaseTransition() =
        runBlocking {
            val directory =
                java.nio.file.Files
                    .createTempDirectory("state-manager-guard")
                    .toFile()
            try {
                val task = initialTask()
                val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
                var guardFilePresentDuringTransition = false
                val unavailable =
                    object : DataRepository by delegate {
                        override suspend fun updateTaskDirectionIfCurrent(
                            expectedTask: Task,
                            newDirection: Int,
                        ): Int {
                            guardFilePresentDuringTransition =
                                java.io.File(directory, "pending_initialization_42").isFile
                            error("database unavailable")
                        }
                    }
                val store =
                    object : InitialSyncCompletionStore {
                        override fun markCompleted(task: Task): Boolean = false

                        override fun isCompleted(task: Task): Boolean = false

                        override fun clear(taskId: Long): Boolean = true
                    }
                val manager =
                    BidirectionalSyncStateManager(
                        task = task,
                        repository = unavailable,
                        store = store,
                        recoveryGuard = InitializationRecoveryGuard(directory),
                    )

                val outcome = manager.persistCompletedTask(persistentTask = true)

                assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
                assertTrue(guardFilePresentDuringTransition)
                assertTrue(java.io.File(directory, "pending_initialization_42").isFile)
            } finally {
                InitializationRecoveryGuard().forget(42L)
                directory.deleteRecursively()
            }
        }

    @Test
    fun failedMarkerClearAfterTransitionSurfacesFailureAndLaterRunCleansMarker() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val delegateStore = InMemoryStore()
            var failClears = true
            val store =
                object : InitialSyncCompletionStore by delegateStore {
                    override fun clear(taskId: Long): Boolean = if (failClears) false else delegateStore.clear(taskId)
                }
            val manager = BidirectionalSyncStateManager(task, repository, store)

            val outcome = manager.persistCompletedTask(persistentTask = true)

            assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, repository.getTask(42L)!!.direction)
            assertTrue(delegateStore.isCompleted(initialTask()))
            assertTrue(delegateStore.completed.isNotEmpty())

            failClears = false
            val nextRunTask = repository.getTask(42L)!!.duplicate()
            assertNull(
                BidirectionalSyncStateManager(nextRunTask, repository, store)
                    .recoverPendingInitialization(),
            )
            assertTrue(delegateStore.completed.isEmpty())
        }

    @Test
    fun unreadableRecoveryMarkerFailsClosedWithoutDestructiveResync() =
        runBlocking {
            val directory =
                java.nio.file.Files
                    .createTempDirectory("guard-read-error")
                    .toFile()
            val marker = java.io.File(directory, "pending_initialization_42")
            try {
                assertTrue(marker.mkdirs())
                java.io.File(marker, "keep").writeText("x")
                val task = initialTask()
                val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
                val store = InMemoryStore()
                val manager =
                    BidirectionalSyncStateManager(
                        task = task,
                        repository = repository,
                        store = store,
                        recoveryGuard = InitializationRecoveryGuard(directory),
                    )

                val outcome = manager.recoverPendingInitialization()

                assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
                assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
                assertEquals(
                    SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                    repository.getTask(42L)!!.direction,
                )
                assertTrue(marker.isDirectory)
            } finally {
                InitializationRecoveryGuard().forget(42L)
                directory.deleteRecursively()
            }
        }

    @Test
    fun nonInitialTaskClearsStaleMarkerAndReportsClearFailure() =
        runBlocking {
            val incremental = initialTask().apply { direction = SyncDirectionObject.SYNC_BIDIRECTIONAL }
            val repository = FakeDataRepository(tasks = mutableListOf(incremental.duplicate()))
            val store = InMemoryStore()
            store.markCompleted(initialTask())

            assertEquals(
                SyncDirectionTransition.Outcome.NotApplicable,
                BidirectionalSyncStateManager(incremental, repository, store)
                    .persistCompletedTask(persistentTask = true),
            )
            assertTrue(store.completed.isEmpty())

            store.markCompleted(initialTask())
            val failingStore =
                object : InitialSyncCompletionStore by store {
                    override fun clear(taskId: Long): Boolean = false
                }
            val outcome =
                BidirectionalSyncStateManager(incremental, repository, failingStore)
                    .persistCompletedTask(persistentTask = true)

            assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertTrue(store.isCompleted(initialTask()))
        }
}
