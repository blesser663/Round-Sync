package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncDirectionTransitionTest {
    private fun initialTask(): Task =
        Task(42).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
            md5sum = true
            wifionly = true
            filterId = 7L
            deleteExcluded = true
            onFailFollowup = 8L
            onSuccessFollowup = 9L
        }

    @Test
    fun successfulInitialBidirectionalRunPersistsInitializedDirectionAndPreservesFields() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))

            val transitioned =
                SyncDirectionTransition.onSyncFinished(
                    task = task,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                )

            assertTrue(transitioned)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            val stored = repository.getTask(42L)!!
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, stored.direction)
            assertEquals("Photos", stored.title)
            assertEquals("drive", stored.remoteId)
            assertEquals(3, stored.remoteType)
            assertEquals("remote/photos", stored.remotePath)
            assertEquals("local/photos", stored.localPath)
            assertTrue(stored.md5sum)
            assertTrue(stored.wifionly)
            assertEquals(7L, stored.filterId)
            assertTrue(stored.deleteExcluded)
            assertEquals(8L, stored.onFailFollowup)
            assertEquals(9L, stored.onSuccessFollowup)
        }

    @Test
    fun failedAndEphemeralRunsDoNotPersistTransition() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))

            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = task,
                    repository = repository,
                    persistentTask = true,
                    successful = false,
                ),
            )
            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = task,
                    repository = repository,
                    persistentTask = false,
                    successful = true,
                ),
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                repository.getTask(42L)!!.direction,
            )
        }

    @Test
    fun alreadyIncrementalAndOtherDirectionsAreUnchanged() =
        runBlocking {
            val incremental = initialTask().apply { direction = SyncDirectionObject.SYNC_BIDIRECTIONAL }
            val copy =
                initialTask().apply {
                    id = 43L
                    direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                }
            val repository = FakeDataRepository(tasks = mutableListOf(incremental.duplicate(), copy.duplicate()))

            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = incremental,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                ),
            )
            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = copy,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                ),
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, repository.getTask(42L)!!.direction)
            assertEquals(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, repository.getTask(43L)!!.direction)
        }

    @Test
    fun transitionUpdatesOnlyDirectionOnLatestStoredTask() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val concurrentEdit =
                task.duplicate().apply {
                    title = "Edited during sync"
                    wifionly = false
                    onFailFollowup = null
                    onSuccessFollowup = 77L
                }
            repository.updateTask(concurrentEdit)

            val transitioned =
                SyncDirectionTransition.onSyncFinished(
                    task = task,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                )

            assertTrue(transitioned)
            val stored = repository.getTask(42L)!!
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, stored.direction)
            assertEquals("Edited during sync", stored.title)
            assertEquals(false, stored.wifionly)
            assertEquals(null, stored.onFailFollowup)
            assertEquals(77L, stored.onSuccessFollowup)
            assertEquals("remote/photos", stored.remotePath)
            assertEquals("local/photos", stored.localPath)
            assertEquals(7L, stored.filterId)
        }

    @Test
    fun initialSyncOnTaskACompletingAfterEditToTaskBDoesNotPromoteB() =
        runBlocking {
            val taskOnA = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(taskOnA.duplicate()))
            val taskOnB =
                taskOnA.duplicate().apply {
                    localPath = "local/edited"
                    remotePath = "remote/edited"
                    md5sum = false
                    filterId = null
                    deleteExcluded = false
                }
            repository.updateTask(taskOnB)

            val outcome =
                SyncDirectionTransition.transitionAfterSync(
                    task = taskOnA,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                )

            assertEquals(SyncDirectionTransition.Outcome.SyncIdentityChanged, outcome)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, taskOnA.direction)
            val stored = repository.getTask(42L)!!
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, stored.direction)
            assertEquals("local/edited", stored.localPath)
            assertEquals("remote/edited", stored.remotePath)
            assertEquals(false, stored.md5sum)
            assertEquals(null, stored.filterId)
            assertEquals(false, stored.deleteExcluded)
        }

    @Test
    fun transitionUsesOnlyAtomicDirectionUpdateOnSuccess() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val repository =
                object : DataRepository by delegate {
                    var conditionalUpdates = 0
                    var fullUpdates = 0
                    var reads = 0

                    override suspend fun updateTaskDirectionIfCurrent(
                        expectedTask: Task,
                        newDirection: Int,
                    ): Int {
                        conditionalUpdates++
                        return delegate.updateTaskDirectionIfCurrent(expectedTask, newDirection)
                    }

                    override suspend fun updateTask(task: Task) {
                        fullUpdates++
                        delegate.updateTask(task)
                    }

                    override suspend fun getTask(id: Long): Task? {
                        reads++
                        return delegate.getTask(id)
                    }
                }

            val outcome =
                SyncDirectionTransition.transitionAfterSync(
                    task = task,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                )

            assertEquals(SyncDirectionTransition.Outcome.Transitioned, outcome)
            assertEquals(1, repository.conditionalUpdates)
            assertEquals(0, repository.fullUpdates)
            assertEquals(0, repository.reads)
        }

    @Test
    fun persistenceFailureIsReportedAndLeavesTaskDirectoryUnchanged() =
        runBlocking {
            val task = initialTask()
            val delegate = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val failure = IllegalStateException("database unavailable")
            val repository =
                object : DataRepository by delegate {
                    override suspend fun updateTaskDirectionIfCurrent(
                        expectedTask: Task,
                        newDirection: Int,
                    ): Int = throw failure
                }

            val outcome =
                SyncDirectionTransition.transitionAfterSync(
                    task = task,
                    repository = repository,
                    persistentTask = true,
                    successful = true,
                )

            assertTrue(outcome is SyncDirectionTransition.Outcome.PersistenceFailed)
            assertEquals(failure, (outcome as SyncDirectionTransition.Outcome.PersistenceFailed).cause)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                delegate.getTask(42L)!!.direction,
            )
            val wrapperFailure =
                runCatching {
                    SyncDirectionTransition.onSyncFinished(
                        task = task,
                        repository = repository,
                        persistentTask = true,
                        successful = true,
                    )
                }.exceptionOrNull()
            assertEquals(failure, wrapperFailure)
        }

    @Test
    fun transitionDoesNotRecreateDeletedTaskOrOverrideConcurrentDirectionEdit() =
        runBlocking {
            val deleted = initialTask()
            val deletedRepository = FakeDataRepository(tasks = mutableListOf(deleted.duplicate()))
            val deletedRepositoryTask = deletedRepository.getTask(42L)!!
            deletedRepository.deleteTask(42L)
            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = deletedRepositoryTask,
                    repository = deletedRepository,
                    persistentTask = true,
                    successful = true,
                ),
            )
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, deletedRepositoryTask.direction)
            assertEquals(0, deletedRepository.tasks.size)

            val edited = initialTask()
            val editedRepository = FakeDataRepository(tasks = mutableListOf(edited.duplicate()))
            val concurrentDirection =
                edited.duplicate().apply { direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE }
            editedRepository.updateTask(concurrentDirection)
            assertFalse(
                SyncDirectionTransition.onSyncFinished(
                    task = edited,
                    repository = editedRepository,
                    persistentTask = true,
                    successful = true,
                ),
            )
            assertEquals(
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                editedRepository.getTask(42L)!!.direction,
            )
            assertEquals(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, edited.direction)
        }
}
