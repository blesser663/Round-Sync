package ca.pkay.rcloneexplorer.workmanager

import android.Manifest
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncFollowupRuntimeTest {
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
        val successes = mutableListOf<Long>()
        val failures = mutableListOf<Pair<Long, String>>()

        override suspend fun showCancelled(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) = Unit

        override suspend fun showSuccess(
            title: String,
            notificationId: Int,
            taskId: Long,
        ) {
            successes += taskId
        }

        override suspend fun showFail(
            title: String,
            notificationId: Int,
            taskId: Long,
            content: String,
        ) {
            failures += taskId to content
        }
    }

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    @Before
    fun setUp() {
        shadowOf(context as android.app.Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        connectWifi()
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        InitializationRecoveryGuard(context.filesDir).forget(41L)
    }

    private fun task(
        id: Long,
        successFollowup: Long? = null,
        failureFollowup: Long? = null,
        filterId: Long? = null,
    ): Task =
        Task(id).apply {
            title = "Task $id"
            remoteId = "drive"
            remoteType = RemoteItem.SFTP
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            onSuccessFollowup = successFollowup
            onFailFollowup = failureFollowup
            this.filterId = filterId
        }

    private fun connectWifi() {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowConnectivityManager = Shadows.shadowOf(connectivityManager)
        val networkInfo =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            )
        shadowConnectivityManager.setActiveNetworkInfo(networkInfo)
        val activeNetwork = connectivityManager.activeNetwork!!
        val capabilities = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowConnectivityManager.setNetworkCapabilities(activeNetwork, capabilities)
    }

    private fun worker(
        input: Data,
        tasks: List<Task>,
        presenter: RecordingPresenter,
        executor: ProcessExecutor,
        followups: MutableList<Pair<Long, List<Long>>> = mutableListOf(),
    ): SyncWorker {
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
                    ): ListenableFuture<Void> = completedFuture()
                },
                object : ForegroundUpdater {
                    override fun setForegroundAsync(
                        context: Context,
                        id: UUID,
                        foregroundInfo: ForegroundInfo,
                    ): ListenableFuture<Void> = completedFuture()
                },
            )
        val repository = FakeDataRepository(tasks = tasks.map { it.duplicate() }.toMutableList())
        return SyncWorker(context, parameters).also {
            it.mRepository = repository
            it.mRclone = Rclone(context, executor)
            it.resultPresenter = presenter
            it.followupScheduler = { taskId, chain -> followups += taskId to chain }
        }
    }

    @Test
    fun followupChainEncodingRoundTripsAndBoundsDepth() {
        val builder = Data.Builder()
        builder.putLongArray(SyncFollowupChain.KEY, longArrayOf(1L, 2L, 3L))
        assertEquals(listOf(1L, 2L, 3L), SyncFollowupChain.decode(builder.build()))
        assertTrue(SyncFollowupChain.contains(listOf(1L, 2L), 2L))
        assertNull(SyncFollowupChain.next(List(SyncFollowupChain.MAX_DEPTH) { it.toLong() }, 99L))
        assertEquals(
            listOf(1L, 2L, 3L),
            SyncFollowupChain.next(listOf(1L, 2L), 3L),
        )
    }

    @Test
    fun repeatedTaskInPersistedChainIsRejectedWithoutLaunchingProcess() =
        runBlocking {
            val repeated = task(42L, successFollowup = 43L, failureFollowup = 44L)
            val other = task(43L)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val input =
                Data
                    .Builder()
                    .putLong(SyncWorker.TASK_ID, 42L)
                    .putLongArray(SyncWorker.FOLLOWUP_CHAIN, longArrayOf(1L, 42L))
                    .build()
            val worker =
                worker(
                    input = input,
                    tasks = listOf(repeated, other),
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            error("must not launch a process")
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertEquals(SyncWorker.FailureReason.FOLLOWUP_CYCLE, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(listOf(42L), presenter.failures.map { it.first })
            assertTrue(
                presenter.failures
                    .single()
                    .second
                    .contains("already part of this follow-up chain"),
            )
            assertTrue(followups.isEmpty())
        }

    @Test
    fun missingFilterFailsClosedWithoutLaunchingProcess() =
        runBlocking {
            val current = task(42L, filterId = 99L)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val input = Data.Builder().putLong(SyncWorker.TASK_ID, 42L).build()
            val worker =
                worker(
                    input = input,
                    tasks = listOf(current),
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            error("must not launch a process without its filter")
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertEquals(SyncWorker.FailureReason.FILTER_MISSING, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertTrue(
                presenter.failures
                    .single()
                    .second
                    .contains("filter no longer exists"),
            )
            assertTrue(followups.isEmpty())
        }

    @Test
    fun failingTaskPassesAncestryToFailureFollowup() =
        runBlocking {
            val current = task(41L, failureFollowup = 45L)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val input =
                Data
                    .Builder()
                    .putLong(SyncWorker.TASK_ID, 41L)
                    .putLongArray(SyncWorker.FOLLOWUP_CHAIN, longArrayOf(40L))
                    .build()
            val worker =
                worker(
                    input = input,
                    tasks = listOf(current),
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            ProcessBuilder("sh", "-c", "exit 1").start()
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(SyncWorker.FailureReason.RCLONE_ERROR, worker.failureReason)
            assertTrue(presenter.successes.isEmpty())
            assertEquals(listOf(41L), presenter.failures.map { it.first })
            assertEquals(45L to listOf(40L, 41L), followups.single())
        }

    @Test
    fun validChainPassesAncestryToSuccessFollowup() =
        runBlocking {
            val current = task(41L, successFollowup = 43L)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawnCalls = AtomicInteger()
            val input =
                Data
                    .Builder()
                    .putLong(SyncWorker.TASK_ID, 41L)
                    .putLongArray(SyncWorker.FOLLOWUP_CHAIN, longArrayOf(40L))
                    .build()
            val worker =
                worker(
                    input = input,
                    tasks = listOf(current),
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawnCalls.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(1, spawnCalls.get())
            assertEquals(43L to listOf(40L, 41L), followups.single())
        }
}
