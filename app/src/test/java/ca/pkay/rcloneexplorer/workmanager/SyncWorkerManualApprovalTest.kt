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
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.data.DataRepository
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
class SyncWorkerManualApprovalTest {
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
            successes += taskId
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

    private class SwitchingRepository(
        private val delegate: FakeDataRepository,
        private val edited: Task,
        private val switchAt: Int = 2,
    ) : DataRepository by delegate {
        var taskReads = 0

        override suspend fun getTask(id: Long): Task? {
            taskReads++
            if (taskReads >= switchAt) {
                delegate.tasks.replaceAll { if (it.id == id) edited.duplicate() else it }
            }
            return delegate.getTask(id)
        }
    }

    private class SwitchingFilterRepository(
        private val delegate: FakeDataRepository,
        private val edited: Filter,
        private val switchAt: Int = 3,
    ) : DataRepository by delegate {
        var filterReads = 0

        override suspend fun getFilter(id: Long): Filter? {
            filterReads++
            if (filterReads >= switchAt) {
                delegate.filters.replaceAll { if (it.id == id) edited else it }
            }
            return delegate.getFilter(id)
        }
    }

    @Before
    fun setUp() {
        ConfigurationGeneration.resetForTest(context)
        context
            .getSharedPreferences("sync_direction_transition", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        ManualRunStatusStore.resetForTest(context)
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

    private fun approvedTask(
        filterId: Long? = null,
        onSuccessFollowup: Long? = null,
        onFailFollowup: Long? = null,
    ): Task =
        Task(42L).apply {
            title = "Photos"
            remoteId = "files"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "/sdcard/photos"
            direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            this.filterId = filterId
            this.onSuccessFollowup = onSuccessFollowup
            this.onFailFollowup = onFailFollowup
        }

    private fun editedTask(): Task =
        approvedTask().apply {
            title = "Photos"
            direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            remotePath = "changed"
        }

    private fun filter(): Filter =
        Filter(7L).apply {
            title = "Rules"
            setFiltersRaw("+ *.jpg\n- *.tmp")
        }

    private fun approvalFor(
        task: Task,
        filter: Filter? = null,
    ): ManualTransferApproval = (ManualTransferApproval.capture(task, filter) as ManualApprovalCapture.Valid).approval

    private fun completedFuture(): ListenableFuture<Void> {
        val future: SettableFuture<Void> = SettableFuture.create()
        future.set(null)
        return future
    }

    private fun worker(
        input: Data,
        repository: DataRepository,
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
        return SyncWorker(context, parameters).also {
            it.mRepository = repository
            it.mRclone = Rclone(context, executor)
            it.resultPresenter = presenter
            it.followupScheduler = { taskId, chain -> followups += taskId to chain }
        }
    }

    private fun manualInput(
        approval: ManualTransferApproval,
        requestId: String = "run-1",
    ): Data =
        Data
            .Builder()
            .putLong(SyncWorker.TASK_ID, approval.taskId)
            .putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
            .putString(ManualTransferApproval.INPUT_KEY, approval.encode())
            .putString(MANUAL_REQUEST_ID, requestId)
            .build()

    @Test
    fun malformedApprovalInputFailsClosedWithoutLaunchingOrRetrying() =
        runBlocking {
            val approved = approvedTask(onSuccessFollowup = 77L, onFailFollowup = 78L)
            val repository = FakeDataRepository(tasks = mutableListOf(approved.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input =
                        Data
                            .Builder()
                            .putLong(SyncWorker.TASK_ID, approved.id)
                            .putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
                            .putString(ManualTransferApproval.INPUT_KEY, "{not-valid-json")
                            .putString(SyncWorker.MANUAL_REQUEST_ID, "run-malformed")
                            .build(),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            error("must not launch")
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
            assertTrue(presenter.failures.single().isNotBlank())
            assertTrue(followups.isEmpty())
        }

    @Test
    fun incompleteManualRequestCannotFallBackToUnreviewedExecution() =
        runBlocking {
            val task = approvedTask()
            val input =
                Data
                    .Builder()
                    .putLong(SyncWorker.TASK_ID, task.id)
                    .putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
                    .putString(SyncWorker.MANUAL_REQUEST_ID, "missing-approval")
                    .build()
            assertRejectedBeforeLaunch(input, task)
            val missingRequest =
                Data
                    .Builder()
                    .putLong(SyncWorker.TASK_ID, task.id)
                    .putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(context))
                    .putString(ManualTransferApproval.INPUT_KEY, approvalFor(task).encode())
                    .build()
            assertRejectedBeforeLaunch(missingRequest, task)
        }

    @Test
    fun changingOnlyAFollowupBlocksTheApprovedTransfer() =
        runBlocking {
            val approved = approvedTask()
            val input = manualInput(approvalFor(approved))
            assertRejectedBeforeLaunch(input, approvedTask(onSuccessFollowup = 77L))
            assertRejectedBeforeLaunch(input, approvedTask(onFailFollowup = 78L))
        }

    @Test
    fun editedApprovalAfterEnqueueLaunchesNothingAndSuppressesFollowups() =
        runBlocking {
            val approved = approvedTask(onSuccessFollowup = 77L, onFailFollowup = 78L)
            val edited =
                editedTask().apply {
                    onSuccessFollowup = 77L
                    onFailFollowup = 78L
                }
            assertRejectedBeforeLaunch(manualInput(approvalFor(approved)), edited)
        }

    private suspend fun assertRejectedBeforeLaunch(
        input: Data,
        edited: Task,
    ) {
        val repository = FakeDataRepository(tasks = mutableListOf(edited.duplicate()))
        val presenter = RecordingPresenter()
        val followups = mutableListOf<Pair<Long, List<Long>>>()
        val spawns = AtomicInteger()
        val captured = mutableListOf<List<String>>()
        val worker =
            worker(
                input = input,
                repository = repository,
                presenter = presenter,
                executor =
                    ProcessExecutor { args, _ ->
                        spawns.incrementAndGet()
                        captured += args.toList()
                        ProcessBuilder("sh", "-c", ":").start()
                    },
                followups = followups,
            )

        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Failure)
        assertEquals(0, spawns.get())
        assertTrue(captured.isEmpty())
        assertTrue(presenter.successes.isEmpty())
        assertEquals(listOf(42L), presenter.failures.map { 42L })
        assertTrue(presenter.failures.single().isNotBlank())
        assertTrue(followups.isEmpty())
    }

    @Test
    fun taskDeletedAfterReviewLaunchesNothingAndExplainsWhy() =
        runBlocking {
            val approved = approvedTask()
            val repository = FakeDataRepository()
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            error("must not launch")
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
            assertTrue(presenter.failures.single().isNotBlank())
            assertTrue(followups.isEmpty())
        }

    @Test
    fun editBetweenInitialLoadAndLaunchIsRecheckedBeforeSpawning() =
        runBlocking {
            val filter = filter()
            val approved = approvedTask(filterId = filter.id)
            val edited = editedTask().apply { filterId = filter.id }
            val delegate =
                FakeDataRepository(
                    tasks = mutableListOf(approved.duplicate()),
                    filters = mutableListOf(filter),
                )
            val repository = SwitchingRepository(delegate, edited)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved, filter)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
            assertTrue(followups.isEmpty())
        }

    @Test
    fun taskEditAfterPreLaunchCheckIsRecheckedInsideSpawnGate() =
        runBlocking {
            val filter = filter()
            val approved = approvedTask(filterId = filter.id)
            val edited = editedTask().apply { filterId = filter.id }
            val delegate =
                FakeDataRepository(
                    tasks = mutableListOf(approved.duplicate()),
                    filters = mutableListOf(filter),
                )
            val repository = SwitchingRepository(delegate, edited, switchAt = 3)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved, filter)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertTrue("Expected final spawn verification read", repository.taskReads >= 3)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
            assertTrue(presenter.failures.single().isNotBlank())
            assertTrue(followups.isEmpty())
        }

    @Test
    fun filterEditAfterPreLaunchCheckIsRecheckedInsideSpawnGate() =
        runBlocking {
            val filter = filter()
            val editedFilter = filter().apply { setFiltersRaw("- *.jpg") }
            val approved = approvedTask(filterId = filter.id)
            val delegate =
                FakeDataRepository(
                    tasks = mutableListOf(approved.duplicate()),
                    filters = mutableListOf(filter),
                )
            val repository = SwitchingFilterRepository(delegate, editedFilter, switchAt = 3)
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved, filter)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                    followups = followups,
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertTrue("Expected final spawn verification filter read", repository.filterReads >= 3)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
            assertTrue(presenter.failures.single().isNotBlank())
            assertTrue(followups.isEmpty())
        }

    @Test
    fun staleApprovalRecordsChangedFieldsForReviewRecovery() =
        runBlocking {
            val approved = approvedTask()
            val edited = editedTask()
            val repository = FakeDataRepository(tasks = mutableListOf(edited.duplicate()))
            val store = ManualRunStatusStore.get(context)
            store.put(
                ManualRunStatus(
                    requestId = "run-1",
                    taskId = approved.id,
                    phase = ManualRunPhase.QUEUED,
                ),
            )
            val presenter = RecordingPresenter()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                )

            worker.doWork()

            assertEquals(0, spawns.get())
            val status = store.get(approved.id)
            assertTrue(status != null)
            assertEquals(ManualRunPhase.TERMINAL, status!!.phase)
            assertEquals(ManualRunOutcome.STALE_APPROVAL, status.outcome)
            assertTrue(ApprovalChange.DIRECTION.name in status.changedFields)
            assertTrue(ApprovalChange.REMOTE_PATH.name in status.changedFields)
        }

    @Test
    fun unchangedApprovedCopyRunsExactApprovedCommandOnce() =
        runBlocking {
            val approved = approvedTask()
            val repository = FakeDataRepository(tasks = mutableListOf(approved.duplicate()))
            val presenter = RecordingPresenter()
            val followups = mutableListOf<Pair<Long, List<Long>>>()
            val captured = mutableListOf<List<String>>()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { args, _ ->
                            spawns.incrementAndGet()
                            captured += args.toList()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                    followups = followups,
                )

            val first = worker.doWork()

            assertTrue(first is ListenableWorker.Result.Success)
            assertEquals(1, spawns.get())
            assertTrue(presenter.successes == listOf(approved.id))
            assertTrue(presenter.failures.isEmpty())
            assertTrue(followups.isEmpty())
            val command = captured.single()
            val copyIndex = command.indexOf("copy")
            assertTrue("expected copy command in $command", copyIndex >= 0)
            assertEquals("/sdcard/photos", command[copyIndex + 1])
            assertEquals("files:photos", command[copyIndex + 2])
            assertTrue(!command.contains("--delete-excluded"))
            assertNull(captured.getOrNull(1))
        }

    @Test
    fun approvedFilterAndDeleteOptionsAreBoundToQueuedRequest() =
        runBlocking {
            val filter = filter()
            val approved = approvedTask(filterId = filter.id).apply { deleteExcluded = true }
            val changedFilter = filter().apply { setFiltersRaw("- *.jpg") }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(approved.duplicate()),
                    filters = mutableListOf(changedFilter),
                )
            val presenter = RecordingPresenter()
            val spawns = AtomicInteger()
            val worker =
                worker(
                    input = manualInput(approvalFor(approved, filter)),
                    repository = repository,
                    presenter = presenter,
                    executor =
                        ProcessExecutor { _, _ ->
                            spawns.incrementAndGet()
                            ProcessBuilder("sh", "-c", ":").start()
                        },
                )

            val result = worker.doWork()

            assertTrue(result is ListenableWorker.Result.Failure)
            assertEquals(0, spawns.get())
            assertTrue(presenter.successes.isEmpty())
        }

    private companion object {
        const val MANUAL_REQUEST_ID = "MANUAL_REQUEST_ID"
    }
}
