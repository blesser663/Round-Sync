package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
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
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncWorkerRemoteResolutionTest {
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

    @Before
    fun clearPreferences() {
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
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

    private fun outputProcess(
        output: String,
        exitCode: Int = 0,
    ): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'; exit $exitCode").start()
    }

    private fun localTask(remoteId: String = "missing"): Task =
        Task(42L).apply {
            title = "Local task"
            this.remoteId = remoteId
            remoteType = RemoteItem.LOCAL
            remotePath = "/$remoteId"
            localPath = "/local"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
        }

    private fun worker(
        task: Task,
        presenter: RecordingPresenter,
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
            it.mRepository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            it.mTask = task
            it.resultPresenter = presenter
            it.followupScheduler = { _, _ -> }
        }
    }

    private fun assertResolutionFailureSkipsSync(
        dumpOutput: String,
        dumpExitCode: Int,
    ) = runBlocking {
        connectWifi()
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        var dumpCalls = 0
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    dumpCalls++
                    outputProcess(dumpOutput, dumpExitCode)
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val presenter = RecordingPresenter()
        val worker = worker(localTask(), presenter)
        worker.mRclone = Rclone(context, executor)

        worker.handleTask()

        assertEquals(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED, worker.failureReason)
        assertEquals(1, dumpCalls)
        assertNull(capturedSyncArgs.get())
        worker.postSync()
        assertTrue(presenter.successes.isEmpty())
        assertEquals(1, presenter.failures.size)
    }

    @Test
    fun catalogLookupFailureSkipsSyncProcessAndReportsFailure() {
        assertResolutionFailureSkipsSync(dumpOutput = "", dumpExitCode = 1)
    }

    @Test
    fun missingLocalRemoteSkipsSyncProcessAndReportsFailure() {
        assertResolutionFailureSkipsSync(
            dumpOutput = """{"other":{"type":"local"}}""",
            dumpExitCode = 0,
        )
    }

    @Test(timeout = 10_000)
    fun cancellationDuringCatalogLookupDestroysDumpProcessWithoutSpawningSync() =
        runBlocking {
            connectWifi()
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val capturedSyncArgs = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, env ->
                    if (args.contains("dump")) {
                        started.countDown()
                        child
                    } else {
                        capturedSyncArgs.set(args.toList())
                        ProcessBuilder("sh", "-c", ":").start()
                    }
                }
            val presenter = RecordingPresenter()
            val worker = worker(localTask(), presenter)
            worker.mRclone = Rclone(context, executor)
            try {
                val job = launch(start = CoroutineStart.UNDISPATCHED) { worker.handleTask() }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
                assertNull(capturedSyncArgs.get())
                assertTrue(presenter.successes.isEmpty())
            } finally {
                child.destroy()
            }
        }
}
