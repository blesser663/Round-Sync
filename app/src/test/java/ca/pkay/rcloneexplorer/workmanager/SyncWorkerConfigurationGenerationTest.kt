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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
            it.followupScheduler = { _, _ -> }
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

    @Test
    @Suppress("LongMethod")
    fun recoveredCrashImportRejectsOldQueuedRequestAndAcceptsNewGenerationRequest() =
        runBlocking(Dispatchers.IO) {
            val generationPrefs =
                context.getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                )
            generationPrefs
                .edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()
            Importer.importJsonForRollback(
                """{"tasks":[{"id":5,"name":"Restored"}],"trigger":[],"filters":[]}""",
                context,
            )

            val restoredTask = task(id = 5L, title = "Restored")
            val tracking =
                TrackingRepository(FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate())))
            val spawns = AtomicInteger(0)
            val commands = mutableListOf<List<String>>()
            val oldWorker =
                worker(
                    input = Data.Builder().putLong(SyncWorker.TASK_ID, 5L).build(),
                    repository = tracking,
                    mTask = null,
                )
            oldWorker.pendingConfigurationReconciler = {}
            oldWorker.mRclone = Rclone(context, executorCapturingCommands(commands, spawns))

            val oldResult = oldWorker.doWork()

            assertTrue(oldResult is ListenableWorker.Result.Failure)
            assertEquals(1L, ConfigurationGeneration.current(context))
            assertTrue(
                !context
                    .getSharedPreferences(
                        ConfigurationGeneration.PREFERENCES_NAME,
                        Context.MODE_PRIVATE,
                    ).contains(ConfigurationGeneration.KEY_PENDING_GENERATION),
            )
            assertEquals(0, tracking.getTaskCalls)
            assertEquals(0, spawns.get())
            assertTrue(commands.isEmpty())

            connectWifi()
            val newRepository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
            val newCommands = mutableListOf<List<String>>()
            val newWorker =
                worker(
                    input =
                        Data
                            .Builder()
                            .putLong(SyncWorker.TASK_ID, restoredTask.id)
                            .putLong(SyncWorker.CONFIG_GENERATION, 1L)
                            .build(),
                    repository = newRepository,
                    mTask = restoredTask,
                )
            newWorker.pendingConfigurationReconciler = {}
            newWorker.mRclone = Rclone(context, executorCapturingCommands(newCommands))

            newWorker.handleTask()

            assertNotEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, newWorker.failureReason)
            assertTrue(newCommands.any { it.contains("sync") || it.contains("copy") })
        }

    @Test
    fun pendingRecoveryReconcilesTriggersAndClearsMarkerBeforeRunningCurrentRequest() =
        runBlocking {
            connectWifi()
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()
            val restoredTask = task(id = 5L, title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
            val commands = mutableListOf<List<String>>()
            var reconciles = 0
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
            worker.pendingConfigurationReconciler = { reconciles++ }
            worker.mRclone = Rclone(context, executorCapturingCommands(commands))

            worker.handleTask()

            assertEquals(1L, ConfigurationGeneration.current(context))
            assertEquals(1, reconciles)
            assertFalse(ConfigurationGeneration.isReconciliationPending(context))
            assertNotEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(commands.any { it.contains("sync") || it.contains("copy") })
        }

    @Test
    fun pendingRecoveryKeepsDurableMarkerWhenReconciliationFailsButStillValidatesGeneration() =
        runBlocking {
            connectWifi()
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()
            val restoredTask = task(id = 5L, title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
            val commands = mutableListOf<List<String>>()
            var reconciles = 0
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
            worker.pendingConfigurationReconciler = {
                reconciles++
                error("scheduler unavailable")
            }
            worker.mRclone = Rclone(context, executorCapturingCommands(commands))

            worker.handleTask()

            assertEquals(1, reconciles)
            assertTrue(ConfigurationGeneration.isReconciliationPending(context))
            assertEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(commands.isEmpty())
        }

    @Test
    fun generationChangeMidStreamStopsProcessAndReportsStaleConfiguration() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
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
            val process = MidStreamProcess()
            val job = launch(Dispatchers.IO) { worker.handleSync(process) }

            assertTrue(process.awaitingSecondLine.await(5, TimeUnit.SECONDS))
            ConfigurationGeneration.advance(context)
            process.releaseSecondLine.countDown()
            job.join()

            assertEquals(SyncWorker.FailureReason.STALE_CONFIGURATION, worker.failureReason)
            assertTrue(process.destroyed.get())
        }

    @Test
    fun handleSyncNonZeroExitMapsToRcloneErrorWithoutSuccessFlag() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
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

            worker.handleSync(
                FakeSyncProcess(
                    stream = ByteArrayInputStream(ByteArray(0)),
                    exitCode = 1,
                ),
            )

            assertEquals(SyncWorker.FailureReason.RCLONE_ERROR, worker.failureReason)
            assertFalse(worker.syncProcessExitedSuccessfully)
        }

    @Test
    fun handleSyncReadFailureMapsToRcloneErrorAndLogs() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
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
            val failingStream =
                object : InputStream() {
                    override fun read(): Int = throw IOException("stream closed")
                }

            worker.handleSync(FakeSyncProcess(stream = failingStream, exitCode = 0))

            assertEquals(SyncWorker.FailureReason.RCLONE_ERROR, worker.failureReason)
            assertFalse(worker.syncProcessExitedSuccessfully)
        }

    @Test
    fun handleSyncInterruptionMapsToCancelledAndRestoresInterruptFlag() =
        runBlocking {
            ConfigurationGeneration.advance(context)
            val restoredTask = task(title = "Restored task")
            val repository = FakeDataRepository(tasks = mutableListOf(restoredTask.duplicate()))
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
            val interruptedStream =
                object : InputStream() {
                    override fun read(): Int = throw InterruptedException("worker stopped")
                }
            try {
                worker.handleSync(FakeSyncProcess(stream = interruptedStream, exitCode = 0))

                assertEquals(SyncWorker.FailureReason.CANCELLED, worker.failureReason)
                assertTrue(Thread.currentThread().isInterrupted)
                assertFalse(worker.syncProcessExitedSuccessfully)
            } finally {
                Thread.interrupted()
            }
        }

    private class FakeSyncProcess(
        private val stream: InputStream,
        private val exitCode: Int,
    ) : Process() {
        private val output = ByteArrayOutputStream()

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = stream

        override fun waitFor(): Int = exitCode

        override fun exitValue(): Int = exitCode

        override fun destroy() = Unit
    }

    private class MidStreamProcess : Process() {
        val awaitingSecondLine = CountDownLatch(1)
        val releaseSecondLine = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)
        private val input = MidStreamInputStream(awaitingSecondLine, releaseSecondLine)
        private val output = ByteArrayOutputStream()

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int = 0

        override fun exitValue(): Int {
            if (!destroyed.get()) throw IllegalThreadStateException("process still running")
            return 1
        }

        override fun destroy() {
            destroyed.set(true)
        }
    }

    private class MidStreamInputStream(
        private val awaitingSecondLine: CountDownLatch,
        private val releaseSecondLine: CountDownLatch,
    ) : InputStream() {
        private val lines =
            listOf(
                "{\"level\":\"info\"}\n".toByteArray(Charsets.UTF_8),
                "{\"level\":\"info\"}\n".toByteArray(Charsets.UTF_8),
            )
        private var lineIndex = 0
        private var offset = 0

        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count <= 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            byteOffset: Int,
            length: Int,
        ): Int {
            if (lineIndex >= lines.size) return -1
            if (lineIndex == 1 && offset == 0) {
                awaitingSecondLine.countDown()
                releaseSecondLine.await()
            }
            val line = lines[lineIndex]
            val remaining = line.size - offset
            val count = minOf(length, remaining)
            System.arraycopy(line, offset, buffer, byteOffset, count)
            offset += count
            if (offset >= line.size) {
                lineIndex++
                offset = 0
            }
            return count
        }
    }
}
