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
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncWorkerSftpTaskTest {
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
    fun setUp() {
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        connectWifi()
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

    private fun persistentSftpTask(
        path: String,
        rootMode: Boolean?,
        direction: Int = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
        remoteType: Int = RemoteItem.SFTP,
    ): Task =
        Task(42L).apply {
            title = "SFTP task"
            remoteId = "drive"
            this.remoteType = remoteType
            remotePath = path
            remoteRootMode = rootMode
            localPath = "/local/task-source"
            this.direction = direction
        }

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    private fun workerParameters(input: Data): WorkerParameters =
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

    private fun worker(
        task: Task,
        presenter: RecordingPresenter,
        executor: ProcessExecutor,
        repository: DataRepository? = null,
    ): SyncWorker {
        val input = Data.Builder().putLong(SyncWorker.TASK_ID, task.id).build()
        return SyncWorker(context, workerParameters(input)).also {
            it.mRepository = repository ?: FakeDataRepository(tasks = mutableListOf(task.duplicate()))
            it.mTask = task
            it.resultPresenter = presenter
            it.followupScheduler = { _, _ -> }
            it.mRclone = Rclone(context, executor)
        }
    }

    private fun scheduledWorker(
        taskId: Long,
        presenter: RecordingPresenter,
        executor: ProcessExecutor,
        repository: DataRepository,
    ): SyncWorker {
        val input =
            Data
                .Builder()
                .putLong(SyncWorker.TASK_ID, taskId)
                .putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
                .build()
        return SyncWorker(context, workerParameters(input)).also {
            it.mRepository = repository
            it.resultPresenter = presenter
            it.followupScheduler = { _, _ -> }
            it.mRclone = Rclone(context, executor)
        }
    }

    private val allDirections =
        listOf(
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
            SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL,
        )

    private fun operands(
        direction: Int,
        args: List<String>,
    ): Pair<String, String> {
        val command =
            when (direction) {
                SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                SyncDirectionObject.SYNC_BIDIRECTIONAL,
                -> "bisync"

                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                -> "copy"

                else -> "sync"
            }
        val index = args.indexOf(command)
        assertTrue("direction $direction command $command in $args", index >= 0)
        val first = args[index + 1]
        val second = args[index + 2]
        return when (direction) {
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            -> second to first

            else -> first to second
        }
    }

    private fun sync(task: Task): Pair<SyncWorker, List<String>?> =
        runBlocking {
            val captured = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, _ ->
                    if (args.any { it == "sync" || it == "copy" || it == "bisync" }) {
                        captured.set(args.toList())
                    }
                    ProcessBuilder("sh", "-c", ":").start()
                }
            val presenter = RecordingPresenter()
            val worker = worker(task, presenter, executor)
            worker.handleTask()
            worker to captured.get()
        }

    @Test
    fun persistentSftpPathsReachEveryDirectionWithExplicitHomeOrRootBase() {
        val cases =
            listOf(
                Triple("/drive", false, "drive:"),
                Triple("/", true, "drive:/"),
                Triple("/photos", false, "drive:photos"),
                Triple("/photos", true, "drive:/photos"),
                Triple("//drive/drive", false, "drive:drive"),
                Triple("//drive/drive", true, "drive:/drive"),
                Triple("/a/b", false, "drive:a/b"),
                Triple("/a/b", true, "drive:/a/b"),
                Triple("/photo ", false, "drive:photo "),
                Triple("/ spaced /trail ", true, "drive:/ spaced /trail "),
                Triple("/drive ", true, "drive:/drive "),
            )
        for ((path, rootMode, expectedRemote) in cases) {
            for (direction in allDirections) {
                val task = persistentSftpTask(path, rootMode, direction)
                val (worker, args) = sync(task)
                val label = "$path rootMode=$rootMode direction=$direction"
                assertTrue(label, args != null)
                val (remote, local) = operands(direction, args!!)
                assertEquals(label, expectedRemote, remote)
                assertEquals(label, "/local/task-source", local)
                assertEquals(label, SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
            }
        }
    }

    @Test
    fun ambiguousLegacySftpTasksFailBeforeSpawningAndReportReselection() =
        runBlocking {
            val ambiguousPaths = listOf("/drive", "/photos", "//drive/drive", "//drive/photos")
            for (path in ambiguousPaths) {
                val captured = AtomicReference<List<String>?>(null)
                val executor =
                    ProcessExecutor { args, _ ->
                        captured.set(args.toList())
                        ProcessBuilder("sh", "-c", ":").start()
                    }
                val presenter = RecordingPresenter()
                val worker = worker(persistentSftpTask(path, rootMode = null), presenter, executor)
                worker.handleTask()

                assertNull(path, captured.get())
                assertEquals(path, SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED, worker.failureReason)
                worker.postSync()
                assertTrue(path, presenter.successes.isEmpty())
                assertEquals(1, presenter.failures.size)
                assertEquals(
                    context.getString(R.string.operation_failed_reselect_remote_folder),
                    presenter.failures.single(),
                )
            }
        }

    @Test
    fun unambiguousLegacySftpPathsKeepLegacyBehavior() {
        val cases =
            listOf(
                "/" to "drive:/",
                "photos" to "drive:photos",
                "photo " to "drive:photo ",
            )
        for ((path, expectedRemote) in cases) {
            val (worker, args) =
                sync(
                    persistentSftpTask(
                        path,
                        rootMode = null,
                        direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    ),
                )
            assertTrue(path, args != null)
            val (remote, local) = operands(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!)
            assertEquals(path, expectedRemote, remote)
            assertEquals(path, "/local/task-source", local)
            assertEquals(path, SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
        }
    }

    @Test
    fun legacyNonSftpLeadingSlashStillUsesOriginalMapping() {
        val cases =
            listOf(
                "/photos" to "drive:/photos",
                "/drive" to "drive:",
            )
        for ((path, expectedRemote) in cases) {
            val (worker, args) =
                sync(
                    persistentSftpTask(
                        path,
                        rootMode = null,
                        direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                        remoteType = RemoteItem.GOOGLE_DRIVE,
                    ),
                )
            assertTrue(path, args != null)
            val (remote, local) = operands(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!)
            assertEquals(path, expectedRemote, remote)
            assertEquals(path, "/local/task-source", local)
            assertEquals(path, SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
        }
    }

    @Test
    fun invalidExplicitSftpStoredPathFailsWithoutSpawning() =
        runBlocking {
            val captured = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, _ ->
                    captured.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            val presenter = RecordingPresenter()
            val worker = worker(persistentSftpTask("//other/photos", rootMode = false), presenter, executor)
            worker.handleTask()

            assertNull(captured.get())
            assertEquals(SyncWorker.FailureReason.INVALID_SYNC_TARGET, worker.failureReason)
            worker.postSync()
            assertTrue(presenter.successes.isEmpty())
            assertEquals(context.getString(R.string.operation_failed), presenter.failures.single())
        }

    @Test
    fun savedTaskSurvivesBackupRestoreAndRunsWithSameExplicitOperand() =
        runBlocking(Dispatchers.IO) {
            AppDatabase.clearInstanceForTest()
            context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
            try {
                val cases =
                    listOf(
                        Triple("/drive", false, "drive:"),
                        Triple("/", true, "drive:/"),
                        Triple("/photos", false, "drive:photos"),
                        Triple("/photos", true, "drive:/photos"),
                        Triple("//drive/drive", true, "drive:/drive"),
                    )
                val repository = LocalDataRepository(context)
                for ((path, rootMode, _) in cases) {
                    repository.createTask(
                        persistentSftpTask(path, rootMode).apply {
                            title = "$path|$rootMode"
                        },
                    )
                }

                val exported = Exporter.create(context)
                DatabaseHandler(context).use { db ->
                    db.allTasks.forEach { db.deleteTask(it.id) }
                    assertEquals(0, db.allTasks.size)
                }
                Importer.importJson(exported, context)
                AppDatabase.clearInstanceForTest()
                val restoredRepository = LocalDataRepository(context)

                for ((path, rootMode, expectedRemote) in cases) {
                    val restored = restoredRepository.allTasks().single { it.title == "$path|$rootMode" }
                    assertEquals(path, restored.remotePath)
                    assertEquals(rootMode, restored.remoteRootMode)

                    val captured = AtomicReference<List<String>?>(null)
                    val executor =
                        ProcessExecutor { args, _ ->
                            if (args.any { it == "sync" }) {
                                captured.set(args.toList())
                            }
                            ProcessBuilder("sh", "-c", ":").start()
                        }
                    val presenter = RecordingPresenter()
                    val worker =
                        scheduledWorker(restored.id, presenter, executor, restoredRepository)
                    worker.doWork()

                    val args = captured.get()
                    assertTrue("$path rootMode=$rootMode", args != null)
                    val (remote, local) =
                        operands(SyncDirectionObject.SYNC_LOCAL_TO_REMOTE, args!!)
                    assertEquals("$path rootMode=$rootMode", expectedRemote, remote)
                    assertEquals("$path rootMode=$rootMode", "/local/task-source", local)
                }
            } finally {
                AppDatabase.clearInstanceForTest()
                context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
            }
        }
}
