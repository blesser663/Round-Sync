package ca.pkay.rcloneexplorer.workmanager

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
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncWorkerConfigurationGenerationTest {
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

    private class TrackingRepository(
        private val delegate: FakeDataRepository,
    ) : DataRepository by delegate {
        var getTaskCalls = 0

        override suspend fun getTask(id: Long): Task? {
            getTaskCalls++
            return delegate.getTask(id)
        }
    }

    private class RecordingPresenter : SyncResultPresenter {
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
        ) = Unit

        override suspend fun showFail(
            title: String,
            notificationId: Int,
            taskId: Long,
            content: String,
        ) = Unit
    }

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    private fun task(
        id: Long = 5L,
        title: String = "Task",
    ): Task =
        Task(id).apply {
            this.title = title
            remoteId = "drive"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "remote"
            localPath = "local"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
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
        repository: DataRepository,
        mTask: Task? = null,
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
            if (mTask != null) it.mTask = mTask
            it.resultPresenter = RecordingPresenter()
            it.followupScheduler = {}
        }
    }

    private fun executorCapturingCommands(
        commands: MutableList<List<String>>,
        spawns: AtomicInteger? = null,
    ): ProcessExecutor =
        ProcessExecutor { args, _ ->
            spawns?.incrementAndGet()
            commands += args.toList()
            if (args.contains("dump")) {
                ProcessBuilder(
                    "sh",
                    "-c",
                    """printf '%s' '{"drive":{"type":"local"}}'""",
                ).start()
            } else {
                ProcessBuilder("sh", "-c", "exit 0").start()
            }
        }

    @Test
    fun legacyRequestWithoutGenerationRunsBeforeFirstRestore() =
        runBlocking {
            connectWifi()
            val oldTask = task(title = "Before restore")
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask.duplicate()))
            val commands = mutableListOf<List<String>>()
            val worker =
                worker(
                    input = Data.Builder().putLong(SyncWorker.TASK_ID, oldTask.id).build(),
                    repository = repository,
                    mTask = oldTask,
                )
            worker.mRclone = Rclone(context, executorCapturingCommands(commands))

            worker.handleTask()

            assertNotEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(commands.any { it.contains("sync") || it.contains("copy") })
        }

    @Test
    fun currentGenerationRequestRunsRestoredTask() =
        runBlocking {
            connectWifi()
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
            val commands = mutableListOf<List<String>>()
            val worker =
                worker(
                    input =
                        Data
                            .Builder()
                            .putLong(SyncWorker.TASK_ID, restoredTask.id)
                            .putLong(SyncWorker.CONFIG_GENERATION, 1L)
                            .build(),
                    repository = repository,
                    mTask = restoredTask,
                )
            worker.mRclone = Rclone(context, executorCapturingCommands(commands))

            worker.handleTask()

            assertNotEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(commands.any { it.contains("sync") || it.contains("copy") })
        }

    @Test
    fun oldQueuedRequestIsRejectedAfterRestoreWithoutLoadingReusedTaskOrLaunchingProcess() =
        runBlocking(Dispatchers.IO) {
            val oldRequest = Data.Builder().putLong(SyncWorker.TASK_ID, 5L).build()
            Importer.importJson(
                """{"tasks":[{"id":5,"name":"Restored B"}],"trigger":[],"filters":[]}""",
                context,
            )
            assertEquals(1L, ConfigurationGeneration.current(context))

            val restoredTask = task(id = 5L, title = "Restored B")
            val tracking =
                TrackingRepository(FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate())))
            val spawns = AtomicInteger(0)
            val commands = mutableListOf<List<String>>()
            val worker =
                worker(
                    input = oldRequest,
                    repository = tracking,
                    mTask = null,
                )
            worker.mRclone = Rclone(context, executorCapturingCommands(commands, spawns))

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, tracking.getTaskCalls)
            assertEquals(0, spawns.get())
            assertTrue(commands.isEmpty())
            assertTrue(runCatching { worker.mTask }.isFailure)
        }

    @Test
    fun staleHandleTaskReportsCancellationAndStartsNoProcess() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored B")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
            val commands = mutableListOf<List<String>>()
            val presenter = RecordingPresenter()
            val worker =
                worker(
                    input =
                        Data
                            .Builder()
                            .putLong(SyncWorker.TASK_ID, restoredTask.id)
                            .putLong(SyncWorker.CONFIG_GENERATION, 0L)
                            .build(),
                    repository = repository,
                    mTask = restoredTask,
                )
            worker.resultPresenter = presenter
            worker.mRclone = Rclone(context, executorCapturingCommands(commands))

            worker.handleTask()

            assertEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(commands.isEmpty())
            worker.postSync()
            assertEquals(listOf(restoredTask.id), presenter.cancellations)
        }
}
