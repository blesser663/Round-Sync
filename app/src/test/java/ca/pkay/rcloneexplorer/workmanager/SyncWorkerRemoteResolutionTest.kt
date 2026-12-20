package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.content.ContextWrapper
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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.preferences.setWifiOnlyTransfers
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.io.File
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

    private class MissingExternalStorageContext(
        base: Context,
    ) : ContextWrapper(base) {
        override fun getExternalFilesDir(type: String?): File? = null
    }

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
        Shadows.shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowConnectivityManager.setNetworkCapabilities(activeNetwork, capabilities)
    }

    private fun connectUnmeteredCellular() {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowConnectivityManager = Shadows.shadowOf(connectivityManager)
        val networkInfo =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_MOBILE,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            )
        shadowConnectivityManager.setActiveNetworkInfo(networkInfo)
        val activeNetwork = connectivityManager.activeNetwork!!
        val capabilities = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        Shadows.shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowConnectivityManager.setNetworkCapabilities(activeNetwork, capabilities)
    }

    private fun disconnectNetwork() {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = Shadows.shadowOf(connectivityManager)
        val networkInfo =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.DISCONNECTED,
                ConnectivityManager.TYPE_WIFI,
                0,
                false,
                NetworkInfo.State.DISCONNECTED,
            )
        shadow.setActiveNetworkInfo(networkInfo)
        shadow.setNetworkCapabilities(connectivityManager.activeNetwork!!, null)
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
        workerContext: Context = context,
    ): SyncWorker {
        val input = Data.Builder().putLong(SyncWorker.TASK_ID, task.id).build()
        return workerWithInput(task, input, presenter, workerContext)
    }

    private fun ephemeralWorker(
        taskJson: String,
        presenter: RecordingPresenter,
        workerContext: Context = context,
    ): SyncWorker {
        val input = Data.Builder().putString(SyncWorker.TASK_EPHEMERAL, taskJson).build()
        return workerWithInput(Task.fromString(taskJson), input, presenter, workerContext)
    }

    private fun workerWithInput(
        task: Task,
        input: Data,
        presenter: RecordingPresenter,
        workerContext: Context = context,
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
        return SyncWorker(workerContext, parameters).also {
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

    private suspend fun assertStorageUnavailableSkipsSync(direction: Int) {
        connectWifi()
        val workerContext = MissingExternalStorageContext(context)
        val capturedSyncArgs = AtomicReference<List<String>?>(null)
        var dumpCalls = 0
        val executor =
            ProcessExecutor { args, env ->
                if (args.contains("dump")) {
                    dumpCalls++
                    outputProcess("""{"local":{"type":"local"}}""")
                } else {
                    capturedSyncArgs.set(args.toList())
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val presenter = RecordingPresenter()
        val task =
            localTask(remoteId = "local").apply {
                this.direction = direction
                title = "Local task"
            }
        val worker = worker(task, presenter, workerContext)
        worker.mRclone = Rclone(workerContext, executor)

        worker.handleTask()

        assertEquals(SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE, worker.failureReason)
        assertEquals(1, dumpCalls)
        assertNull(capturedSyncArgs.get())
        worker.postSync()
        assertTrue(presenter.successes.isEmpty())
        assertEquals(
            listOf(
                context.getString(
                    R.string.operation_failed_local_storage_unavailable,
                    task.title,
                ),
            ),
            presenter.failures,
        )
    }

    @Test
    fun unavailableManagedLocalStorageSkipsSyncForAllDirectionsAndReportsLocalizedFailure() =
        runBlocking {
            val directions =
                listOf(
                    SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                    SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                    SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
                    SyncDirectionObject.SYNC_BIDIRECTIONAL,
                )
            for (direction in directions) {
                assertStorageUnavailableSkipsSync(direction)
            }
        }

    @Test
    fun structuredEphemeralSyncFailsClosedWhenManagedLocalStorageUnavailable() =
        runBlocking {
            connectWifi()
            val workerContext = MissingExternalStorageContext(context)
            val taskJson =
                "{\"id\":99,\"title\":\"Explorer sync\",\"remoteId\":\"local\"," +
                    "\"remoteType\":${RemoteItem.LOCAL},\"remotePath\":\"/local\"," +
                    "\"localPath\":\"/local\",\"direction\":1," +
                    "\"syncTarget\":{\"version\":1,\"remoteName\":\"local\",\"rootMode\":false," +
                    "\"relativeSegments\":[]}}"
            val capturedSyncArgs = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, _ ->
                    if (args.contains("dump")) {
                        outputProcess("""{"local":{"type":"local"}}""")
                    } else {
                        capturedSyncArgs.set(args.toList())
                        ProcessBuilder("sh", "-c", ":").start()
                    }
                }
            val presenter = RecordingPresenter()
            val worker = ephemeralWorker(taskJson, presenter, workerContext)
            worker.mRclone = Rclone(workerContext, executor)

            worker.handleTask()

            assertEquals(SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE, worker.failureReason)
            assertNull(capturedSyncArgs.get())
            worker.postSync()
            assertTrue(presenter.successes.isEmpty())
            assertEquals(
                listOf(
                    context.getString(
                        R.string.operation_failed_local_storage_unavailable,
                        "Explorer sync",
                    ),
                ),
                presenter.failures,
            )
        }

    @Test
    fun pathAliasTaskStillRunsWhenExternalStorageUnavailable() =
        runBlocking {
            connectWifi()
            val workerContext = MissingExternalStorageContext(context)
            val capturedSyncArgs = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, env ->
                    if (args.contains("dump")) {
                        outputProcess(
                            """{"internal":{"type":"alias","remote":"/storage/internal"}}""",
                        )
                    } else {
                        capturedSyncArgs.set(args.toList())
                        ProcessBuilder("sh", "-c", ":").start()
                    }
                }
            val presenter = RecordingPresenter()
            val task = localTask(remoteId = "internal")
            val worker = worker(task, presenter, workerContext)
            worker.mRclone = Rclone(workerContext, executor)

            worker.handleTask()

            assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
            val args = capturedSyncArgs.get()
            assertNotNull(args)
            assertTrue(args!!.contains("internal:/"))
            worker.postSync()
            assertEquals(1, presenter.successes.size)
            assertTrue(presenter.failures.isEmpty())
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

    private suspend fun runLegacyEphemeralSync(
        remotePath: String,
        catalog: String = """{"drive":{"type":"drive"}}""",
    ): Triple<SyncWorker, RecordingPresenter, List<String>?> {
        connectWifi()
        val taskJson =
            """{"id":99,"title":"Explorer sync","remoteId":"drive",""" +
                """"remotePath":"$remotePath","localPath":"/local","direction":1}"""
        val captured = AtomicReference<List<String>?>(null)
        val executor =
            ProcessExecutor { args, _ ->
                if (args.contains("dump")) {
                    outputProcess(catalog)
                } else {
                    if (args.any { it == "sync" || it == "copy" || it == "bisync" }) {
                        captured.set(args.toList())
                    }
                    ProcessBuilder("sh", "-c", ":").start()
                }
            }
        val presenter = RecordingPresenter()
        val worker = ephemeralWorker(taskJson, presenter)
        worker.mRclone = Rclone(context, executor)
        worker.handleTask()
        return Triple(worker, presenter, captured.get())
    }

    @Test
    fun legacyUnversionedEphemeralCanonicalRootReconstructsHomeTarget() =
        runBlocking {
            val (worker, _, args) = runLegacyEphemeralSync("//drive")
            assertNotNull(args)
            val commandIndex = args!!.indexOf("sync")
            assertTrue(commandIndex >= 0)
            assertEquals("/local", args[commandIndex + 1])
            assertEquals("drive:", args[commandIndex + 2])
            assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
        }

    @Test
    fun legacyUnversionedEphemeralDrivePathReconstructsHomeTarget() =
        runBlocking {
            val (worker, _, args) = runLegacyEphemeralSync("/drive")
            assertNotNull(args)
            val commandIndex = args!!.indexOf("sync")
            assertTrue(commandIndex >= 0)
            assertEquals("drive:", args[commandIndex + 2])
            assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
        }

    @Test
    fun legacyUnversionedEphemeralNonSftpLeadingSlashReconstructsRootTarget() =
        runBlocking {
            val (worker, _, args) = runLegacyEphemeralSync("/photos")
            assertNotNull(args)
            val commandIndex = args!!.indexOf("sync")
            assertTrue(commandIndex >= 0)
            assertEquals("drive:/photos", args[commandIndex + 2])
            assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
        }

    @Test
    fun legacyUnversionedEphemeralSftpRelativeAndRootStayUnambiguous() =
        runBlocking {
            val cases = listOf("photos" to "drive:photos", "/" to "drive:/")
            for ((remotePath, expected) in cases) {
                val (worker, _, args) =
                    runLegacyEphemeralSync(
                        remotePath = remotePath,
                        catalog = """{"drive":{"type":"sftp"}}""",
                    )
                assertNotNull("path $remotePath", args)
                val commandIndex = args!!.indexOf("sync")
                assertTrue("path $remotePath", commandIndex >= 0)
                assertEquals("path $remotePath", expected, args[commandIndex + 2])
                assertEquals("path $remotePath", SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
            }
        }

    @Test
    fun legacyUnversionedEphemeralAmbiguousSftpPathFailsClosedForReselection() =
        runBlocking {
            val cases = listOf("/drive", "/photos", "//drive", "//drive/photos")
            for (remotePath in cases) {
                val (worker, presenter, args) =
                    runLegacyEphemeralSync(
                        remotePath = remotePath,
                        catalog = """{"drive":{"type":"sftp"}}""",
                    )
                assertNull("path $remotePath", args)
                assertEquals(
                    "path $remotePath",
                    SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                    worker.failureReason,
                )
                worker.postSync()
                assertTrue("path $remotePath", presenter.successes.isEmpty())
                assertEquals(
                    "path $remotePath",
                    listOf(context.getString(R.string.operation_failed_reselect_remote_folder)),
                    presenter.failures,
                )
            }
        }

    @Test
    fun structuredEphemeralSyncPreservesExplicitHomeModeTarget() =
        runBlocking {
            connectWifi()
            val taskJson =
                "{\"id\":99,\"title\":\"Explorer sync\",\"remoteId\":\"drive\"," +
                    "\"remotePath\":\"/drive\",\"localPath\":\"/local\",\"direction\":1," +
                    "\"syncTarget\":{\"version\":1,\"remoteName\":\"drive\",\"rootMode\":false," +
                    "\"relativeSegments\":[\"drive\"]}}"
            val captured = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, env ->
                    if (args.contains("sync")) {
                        captured.set(args.toList())
                    }
                    ProcessBuilder("sh", "-c", ":").start()
                }
            val presenter = RecordingPresenter()
            val worker = ephemeralWorker(taskJson, presenter)
            worker.mRclone = Rclone(context, executor)

            worker.handleTask()

            val args = captured.get()
            assertNotNull(args)
            val commandIndex = args!!.indexOf("sync")
            assertTrue(commandIndex >= 0)
            assertEquals("drive:drive", args[commandIndex + 2])
        }

    @Test
    fun structuredEphemeralSyncUsesVersionedAbsoluteTarget() =
        runBlocking {
            connectWifi()
            val taskJson =
                "{\"id\":99,\"title\":\"Explorer sync\",\"remoteId\":\"drive\"," +
                    "\"remotePath\":\"/folder\",\"localPath\":\"/local\",\"direction\":1," +
                    "\"syncTarget\":{\"version\":1,\"remoteName\":\"drive\",\"rootMode\":true," +
                    "\"relativeSegments\":[\"folder\"]}}"
            val captured = AtomicReference<List<String>?>(null)
            val executor =
                ProcessExecutor { args, env ->
                    if (args.contains("sync")) {
                        captured.set(args.toList())
                    }
                    ProcessBuilder("sh", "-c", ":").start()
                }
            val presenter = RecordingPresenter()
            val worker = ephemeralWorker(taskJson, presenter)
            worker.mRclone = Rclone(context, executor)

            worker.handleTask()

            val args = captured.get()
            assertNotNull(args)
            val commandIndex = args!!.indexOf("sync")
            assertTrue(commandIndex >= 0)
            assertEquals("/local", args[commandIndex + 1])
            assertEquals("drive:/folder", args[commandIndex + 2])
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

    @Test
    fun globalWifiOnlyAppliesToSavedTasksOnUnmeteredCellular() =
        runBlocking {
            connectUnmeteredCellular()
            val store = context.appContainer.settingsStore
            store.setWifiOnlyTransfers(true)
            try {
                val presenter = RecordingPresenter()
                val task =
                    Task(42L).apply {
                        title = "Cellular task"
                        remoteId = "drive"
                        remoteType = RemoteItem.GOOGLE_DRIVE
                        remotePath = "//drive"
                        localPath = "/local"
                        direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                        wifionly = false
                    }
                val worker = worker(task, presenter)

                worker.handleTask()

                assertEquals(SyncWorker.FailureReason.NO_UNMETERED, worker.failureReason)
                worker.postSync()
                assertTrue(presenter.successes.isEmpty())
                assertEquals(
                    listOf(
                        context.getString(
                            R.string.operation_failed_no_unmetered,
                            task.title,
                        ),
                    ),
                    presenter.failures,
                )
            } finally {
                store.setWifiOnlyTransfers(false)
            }
        }

    @Test
    fun offlineLocalCopyStillRunsWhenWifiOnlyIsEnabled() =
        runBlocking {
            disconnectNetwork()
            val store = context.appContainer.settingsStore
            store.setWifiOnlyTransfers(true)
            try {
                val capturedSyncArgs = AtomicReference<List<String>?>(null)
                val executor =
                    ProcessExecutor { args, env ->
                        if (args.contains("dump")) {
                            outputProcess(
                                """{"internal":{"type":"alias","remote":"/storage/internal"}}""",
                            )
                        } else {
                            capturedSyncArgs.set(args.toList())
                            ProcessBuilder("sh", "-c", ":").start()
                        }
                    }
                val presenter = RecordingPresenter()
                val task =
                    localTask(remoteId = "internal").apply {
                        title = "Offline local task"
                        wifionly = true
                    }
                val worker = worker(task, presenter)
                worker.mRclone = Rclone(context, executor)

                worker.handleTask()

                assertEquals(SyncWorker.FailureReason.NO_FAILURE, worker.failureReason)
                val args = capturedSyncArgs.get()
                assertNotNull(args)
                assertTrue(args!!.contains("internal:/"))
                worker.postSync()
                assertEquals(1, presenter.successes.size)
                assertTrue(presenter.failures.isEmpty())
            } finally {
                store.setWifiOnlyTransfers(false)
            }
        }
}
