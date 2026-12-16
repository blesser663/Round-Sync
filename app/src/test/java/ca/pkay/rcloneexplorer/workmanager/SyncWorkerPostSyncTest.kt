package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.data.DataRepository
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncWorkerPostSyncTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext<RoundSyncApplication>()

    private class DirectTaskExecutor : TaskExecutor {
        private val direct = Executor { command -> command.run() }
        private val serial =
            object : SerialExecutor {
                override fun execute(command: Runnable) {
                    command.run()
                }

                override fun hasPendingTasks(): Boolean = false
            }

        override fun getMainThreadExecutor(): Executor = direct

        override fun getSerialTaskExecutor(): SerialExecutor = serial
    }

    private class RecordingPresenter : SyncResultPresenter {
        val successes = mutableListOf<Pair<Int, Long>>()
        val failures = mutableListOf<String>()
        val cancellations = mutableListOf<Long>()

        override suspend fun showCancelled(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) {
            cancellations += taskId
        }

        override suspend fun showSuccess(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) {
            successes += notificationId to taskId
        }

        override suspend fun showFail(
            title: String,
            notificationId: Int,
            taskId: Long,
            content: String,
        ) {
            failures += content
        }
    }

    private fun initialTask(): Task =
        Task(42L).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
            onFailFollowup = -1L
            onSuccessFollowup = 9L
        }

    private fun worker(
        task: Task,
        repository: DataRepository,
        presenter: RecordingPresenter,
        followups: MutableList<Long>,
    ): SyncWorker {
        val input = Data.Builder().putLong(SyncWorker.TASK_ID, task.id).build()
        val parameters =
            WorkerParameters(
                UUID.randomUUID(),
                input,
                emptyList(),
                WorkerParameters.RuntimeExtras(),
                0,
                0,
                Executor { command -> command.run() },
                DirectTaskExecutor(),
                WorkerFactory.getDefaultWorkerFactory(),
                object : ProgressUpdater {
                    override fun updateProgress(
                        context: Context,
                        id: UUID,
                        data: Data,
                    ): ListenableFuture<Void> = SettableFuture.create()
                },
                object : ForegroundUpdater {
                    override fun setForegroundAsync(
                        context: Context,
                        id: UUID,
                        foregroundInfo: ForegroundInfo,
                    ): ListenableFuture<Void> = SettableFuture.create()
                },
            )
        return SyncWorker(context, parameters).also {
            it.mRepository = repository
            it.mTask = task
            it.resultPresenter = presenter
            it.followupScheduler = { taskId, _ -> followups += taskId }
        }
    }

    @Before
    fun clearPendingInitialization() {
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        InitializationRecoveryGuard(context.filesDir).forget(42L)
    }

    @After
    fun cleanUp() {
        clearPendingInitialization()
    }

    @Test
    fun initializationPersistenceFailureIsReportedAsFailureWithoutSuccessFollowup() =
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
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            worker.failureReason = SyncWorker.FailureReason.NO_FAILURE

            worker.postSync()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(1, presenter.failures.size)
            assertTrue(followups.isEmpty())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                delegate.getTask(42L)!!.direction,
            )
            assertTrue(worker.initialSyncStore.isCompleted(task))
        }

    @Test
    fun markerPersistenceFailureIsReportedAsFailureWithoutSuccessFollowup() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            var markCalls = 0
            worker.initialSyncStore =
                object : InitialSyncCompletionStore {
                    override fun markCompleted(task: Task): Boolean {
                        markCalls++
                        return false
                    }

                    override fun isCompleted(task: Task): Boolean = false

                    override fun clear(taskId: Long): Boolean = true
                }
            worker.failureReason = SyncWorker.FailureReason.NO_FAILURE

            worker.postSync()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, worker.failureReason)
            assertEquals(1, markCalls)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(1, presenter.failures.size)
            assertTrue(followups.isEmpty())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                repository.getTask(42L)!!.direction,
            )
        }

    @Test
    fun markerClearFailureAfterTransitionReportsFailureWithoutSuccessFollowup() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            worker.initialSyncStore =
                object : InitialSyncCompletionStore {
                    override fun markCompleted(task: Task): Boolean = true

                    override fun isCompleted(task: Task): Boolean = true

                    override fun clear(taskId: Long): Boolean = false
                }
            worker.failureReason = SyncWorker.FailureReason.NO_FAILURE

            worker.postSync()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(1, presenter.failures.size)
            assertTrue(followups.isEmpty())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                repository.getTask(42L)!!.direction,
            )
        }

    @Test
    fun markerAndDirectionPersistenceFailureReportsFailureWithoutPromotingTask() =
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
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            worker.initialSyncStore =
                object : InitialSyncCompletionStore {
                    override fun markCompleted(task: Task): Boolean = false

                    override fun isCompleted(task: Task): Boolean = false

                    override fun clear(taskId: Long): Boolean = true
                }
            worker.failureReason = SyncWorker.FailureReason.NO_FAILURE

            worker.postSync()

            assertEquals(SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(1, presenter.failures.size)
            assertTrue(followups.isEmpty())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                delegate.getTask(42L)!!.direction,
            )
        }

    @Test
    fun successfulProcessResultStillPersistsCompletionAfterCancellationFlag() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            worker.failureReason = SyncWorker.FailureReason.CANCELLED
            worker.syncProcessExitedSuccessfully = true

            worker.postSync()

            assertEquals(1, presenter.successes.size)
            assertTrue(presenter.cancellations.isEmpty())
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                repository.getTask(42L)!!.direction,
            )
        }

    @Test
    fun successfulInitializationTransitionsAndSchedulesSuccessFollowup() =
        runBlocking {
            val task = initialTask()
            val repository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Long>()
            val worker = worker(task, repository, presenter, followups)
            worker.failureReason = SyncWorker.FailureReason.NO_FAILURE

            worker.postSync()

            assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
            assertEquals(1, presenter.successes.size)
            assertTrue(presenter.failures.isEmpty())
            assertEquals(listOf(9L), followups)
            assertEquals(SyncDirectionObject.SYNC_BIDIRECTIONAL, task.direction)
            assertEquals(
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                repository.getTask(42L)!!.direction,
            )
            assertFalse(worker.initialSyncStore.isCompleted(task))
        }
}
