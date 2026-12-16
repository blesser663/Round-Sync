package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncWorkerProcessOwnershipTest {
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

    @Before
    fun setUp() {
        shadowOf(context as android.app.Application).grantPermissions(
            android.Manifest.permission.POST_NOTIFICATIONS,
        )
        connectWifi()
        try {
            WorkManager.initialize(
                context,
                Configuration.Builder().setExecutor { command -> command.run() }.build(),
            )
        } catch (_: IllegalStateException) {
            // WorkManager is a process singleton and may already be initialized.
        }
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun registry() =
        ProcessOwnershipRegistry(
            graceMillis = 20,
            forceWaitMillis = 30,
            monitorIntervalMillis = 5,
        )

    private fun task(id: Long): Task =
        Task(id).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote/photos"
            localPath = "local/photos"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            onFailFollowup = -1L
            onSuccessFollowup = -1L
        }

    private fun connectWifi() {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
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
        task: Task,
        presenter: RecordingPresenter,
        registry: ProcessOwnershipRegistry,
        rclone: Rclone,
        followups: MutableList<Pair<Long, List<Long>>> = mutableListOf(),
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
        return SyncWorker(context, parameters).also {
            it.mRepository = FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            it.resultPresenter = presenter
            it.followupScheduler = { taskId, chain -> followups += taskId to chain }
            it.processOwnershipRegistry = registry
            it.mRclone = rclone
        }
    }

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    @Test
    @Suppress("LongMethod")
    fun stubbornResidualBlocksSecondRunWithVisibleFailureAndRecoversAfterExit() =
        runBlocking {
            val task =
                task(4242L).apply {
                    onFailFollowup = 9001L
                }
            val registry = registry()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val stubborn = ControlledNativeProcess(blockErrorStream = true)
            val normal = ControlledNativeProcess(initiallyExited = true, exitCode = 0)
            val current = AtomicReference<Process>(stubborn)
            val spawns = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawns.incrementAndGet()
                        current.get()
                    },
                )
            val firstPresenter = RecordingPresenter()
            val firstWorker = worker(task, firstPresenter, registry, rclone, followups)
            val thrown = AtomicReference<Throwable?>()
            val job =
                launch(Dispatchers.IO) {
                    try {
                        firstWorker.doWork()
                    } catch (error: CancellationException) {
                        thrown.set(error)
                        throw error
                    }
                }
            try {
                assertTrue(stubborn.errorReadStarted.await(5, TimeUnit.SECONDS))
                val cancelStarted = System.nanoTime()
                withTimeout(5_000) { job.cancelAndJoin() }
                val cancelElapsedNanos = System.nanoTime() - cancelStarted

                assertTrue(thrown.get() is CancellationException)
                assertTrue(cancelElapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertEquals(1, spawns.get())
                assertTrue(stubborn.isProcessAlive())
                assertEquals(1, registry.unresolvedKeyCount())
                assertTrue(firstWorker.hasRetainedProcessReference)
                val expectedFailure =
                    context.getString(R.string.operation_failed_process_still_running, task.title)
                assertTrue(firstPresenter.failures.contains(expectedFailure))
                assertTrue("Residual failure must not enqueue a process", followups.isEmpty())

                val secondPresenter = RecordingPresenter()
                val secondWorker = worker(task, secondPresenter, registry, rclone, followups)
                val secondStarted = System.nanoTime()
                val secondResult = secondWorker.doWork()
                val secondElapsedNanos = System.nanoTime() - secondStarted

                assertTrue(secondResult is ListenableWorker.Result.Failure)
                assertTrue(secondElapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertEquals(1, spawns.get())
                assertEquals(SyncWorker.FailureReason.PROCESS_STILL_RUNNING, secondWorker.failureReason)
                assertTrue(secondPresenter.failures.contains(expectedFailure))
                assertTrue("Refused run must not enqueue a process", followups.isEmpty())
                assertEquals(1, registry.unresolvedKeyCount())

                stubborn.markExited(0)
                awaitCondition { !registry.isTracked(SyncWorker.syncOwnershipKey(task.id)) }
                assertEquals(0, registry.unresolvedKeyCount())

                current.set(normal)
                val thirdPresenter = RecordingPresenter()
                val thirdWorker = worker(task, thirdPresenter, registry, rclone, followups)
                val thirdResult = thirdWorker.doWork()

                assertTrue(thirdResult is ListenableWorker.Result.Success)
                assertEquals(2, spawns.get())
                assertEquals(1, thirdPresenter.successes.size)
                assertTrue(thirdPresenter.failures.isEmpty())
                assertTrue(followups.isEmpty())
                assertEquals(0, registry.activeKeyCount())
                assertFalse(thirdWorker.hasRetainedProcessReference)
            } finally {
                stubborn.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun normalProcessExitReleasesOwnershipForLaterRun() =
        runBlocking {
            val task = task(4343L)
            val registry = registry()
            val normal = ControlledNativeProcess(initiallyExited = true, exitCode = 0)
            val spawns = AtomicInteger()
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ ->
                        spawns.incrementAndGet()
                        normal
                    },
                )
            try {
                val firstPresenter = RecordingPresenter()
                val firstWorker = worker(task, firstPresenter, registry, rclone)
                val firstResult = firstWorker.doWork()
                assertTrue(firstResult is ListenableWorker.Result.Success)
                assertEquals(0, registry.activeKeyCount())
                assertFalse(firstWorker.hasRetainedProcessReference)

                val secondPresenter = RecordingPresenter()
                val secondWorker = worker(task, secondPresenter, registry, rclone)
                val secondResult = secondWorker.doWork()
                assertTrue(secondResult is ListenableWorker.Result.Success)
                assertEquals(2, spawns.get())
                assertEquals(0, registry.activeKeyCount())
            } finally {
                registry.clearForTests()
            }
        }

    private suspend fun awaitCondition(
        timeoutMillis: Long = 2_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            if (System.nanoTime() >= deadline) {
                throw AssertionError("Condition was not met within $timeoutMillis ms")
            }
            delay(5)
        }
    }
}
