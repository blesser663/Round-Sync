package ca.pkay.rcloneexplorer.services

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Services.TriggerScheduling
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import ca.pkay.rcloneexplorer.Services.TriggerWorkQueue
import ca.pkay.rcloneexplorer.launchStartupConfigurationRecovery
import ca.pkay.rcloneexplorer.scheduleStartupConfigurationRecovery
import ca.pkay.rcloneexplorer.workmanager.TriggerWorker
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Suppress("LargeClass")
class TriggerServiceSchedulingTest {
    private data class PendingRequest(
        val periodic: Boolean,
        val request: WorkRequest,
    )

    private class FakeTriggerWorkQueue : TriggerWorkQueue {
        val pending = linkedMapOf<String, PendingRequest>()
        val cancelled = mutableListOf<String>()
        var runningKind: TriggerWorkKind? = null
        var cancelAllFailure: RuntimeException? = null

        override fun enqueueUniqueWork(
            name: String,
            policy: ExistingWorkPolicy,
            request: OneTimeWorkRequest,
        ) {
            if (name !in pending || policy == ExistingWorkPolicy.REPLACE) {
                pending[name] = PendingRequest(periodic = false, request = request)
            }
        }

        override fun enqueueUniquePeriodicWork(
            name: String,
            policy: ExistingPeriodicWorkPolicy,
            request: PeriodicWorkRequest,
        ) {
            pending[name] = PendingRequest(periodic = true, request = request)
        }

        override fun cancelUniqueWork(name: String) {
            cancelled += name
            pending.remove(name)
        }

        override fun cancelAllTriggerWork() {
            cancelAllFailure?.let { throw it }
            cancelled += "all"
            pending.clear()
        }

        override suspend fun runningWorkKind(triggerId: Long): TriggerWorkKind? = runningKind
    }

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun resetGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun clearGeneration() {
        ConfigurationGeneration.resetForTest(context)
    }

    private fun task(id: Long = 10L) = Task(id).apply { title = "Task" }

    private fun trigger(
        id: Long = 1L,
        type: Int = Trigger.TRIGGER_TYPE_SCHEDULE,
        enabled: Boolean = true,
        target: Long = 10L,
        time: Int = 600,
    ) = Trigger(id).apply {
        title = "Trigger"
        isEnabled = enabled
        this.type = type
        triggerTarget = target
        this.time = time
    }

    private fun service(
        repository: FakeDataRepository,
        queue: FakeTriggerWorkQueue,
        scheduled: MutableList<Task>,
    ) = TriggerService(
        c = context,
        repository = repository,
        scheduleTask = { scheduled += it },
        workQueue = queue,
        nowMillis = { 1_786_859_700_000L },
    )

    private suspend fun dispatch(
        service: TriggerService,
        inputData: Data,
    ) = TriggerWorker.dispatch(
        inputData = inputData,
        currentGeneration = ConfigurationGeneration.current(context),
    ) { triggerId, kind -> service.runTriggerWork(triggerId, kind) }

    @Test
    fun switchingFromDailyToIntervalCancelsStaleOneTimeWork() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val daily = trigger(type = Trigger.TRIGGER_TYPE_SCHEDULE, time = 630)
            repository.triggers += daily

            service.queueSingleTrigger(daily)
            assertEquals(setOf(TriggerScheduling.scheduleName(daily.id)), queue.pending.keys)
            assertFalse(queue.pending.getValue(TriggerScheduling.scheduleName(daily.id)).periodic)

            val interval =
                daily.duplicate().apply {
                    type = Trigger.TRIGGER_TYPE_INTERVAL
                    time = 15
                }
            repository.updateTrigger(interval)
            service.queueSingleTrigger(interval)

            assertEquals(setOf(TriggerScheduling.intervalName(interval.id)), queue.pending.keys)
            assertTrue(queue.pending.getValue(TriggerScheduling.intervalName(interval.id)).periodic)
            assertTrue(TriggerScheduling.scheduleName(interval.id) in queue.cancelled)
            assertTrue(scheduled.isEmpty())
        }

    @Test
    fun switchingFromIntervalToDailyCancelsStalePeriodicWork() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val interval = trigger(type = Trigger.TRIGGER_TYPE_INTERVAL, time = 30)
            repository.triggers += interval

            service.queueSingleTrigger(interval)
            assertEquals(setOf(TriggerScheduling.intervalName(interval.id)), queue.pending.keys)

            val daily =
                interval.duplicate().apply {
                    type = Trigger.TRIGGER_TYPE_SCHEDULE
                    time = 600
                }
            repository.updateTrigger(daily)
            service.queueSingleTrigger(daily)

            assertEquals(setOf(TriggerScheduling.scheduleName(daily.id)), queue.pending.keys)
            assertFalse(queue.pending.getValue(TriggerScheduling.scheduleName(daily.id)).periodic)
            assertTrue(TriggerScheduling.intervalName(daily.id) in queue.cancelled)
            assertTrue(scheduled.isEmpty())
        }

    @Test
    fun savingDisabledTriggerActivelyCancelsBothScheduleKinds() =
        runBlocking {
            for (type in listOf(Trigger.TRIGGER_TYPE_SCHEDULE, Trigger.TRIGGER_TYPE_INTERVAL)) {
                val repository = FakeDataRepository(tasks = mutableListOf(task()))
                val queue = FakeTriggerWorkQueue()
                val scheduled = mutableListOf<Task>()
                val service = service(repository, queue, scheduled)
                val enabled = trigger(type = type, enabled = true)
                repository.triggers += enabled
                service.queueSingleTrigger(enabled)
                assertEquals(1, queue.pending.size)

                val disabled = enabled.duplicate().apply { isEnabled = false }
                repository.updateTrigger(disabled)
                service.queueSingleTrigger(disabled)

                assertTrue("No work may remain for disabled type $type", queue.pending.isEmpty())
                assertTrue(TriggerScheduling.scheduleName(disabled.id) in queue.cancelled)
                assertTrue(TriggerScheduling.intervalName(disabled.id) in queue.cancelled)
            }
        }

    @Test
    fun staleDeliveredScheduleRequestAfterEditStartsZeroTasksAndKeepsIntervalWork() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val interval = trigger(type = Trigger.TRIGGER_TYPE_INTERVAL, time = 15)
            repository.triggers += interval
            service.queueSingleTrigger(interval)
            queue.runningKind = TriggerWorkKind.SCHEDULE

            service.runTriggerWork(interval.id)

            assertTrue(scheduled.isEmpty())
            assertEquals(setOf(TriggerScheduling.intervalName(interval.id)), queue.pending.keys)
            assertTrue(repository.triggers.single().isEnabled)
            assertTrue(TriggerScheduling.scheduleName(interval.id) in queue.cancelled)
        }

    @Test
    fun staleDeliveredIntervalRequestAfterEditStartsZeroTasksAndKeepsScheduleWork() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val daily = trigger(type = Trigger.TRIGGER_TYPE_SCHEDULE, time = 600)
            repository.triggers += daily
            service.queueSingleTrigger(daily)
            queue.runningKind = TriggerWorkKind.INTERVAL

            service.runTriggerWork(daily.id)

            assertTrue(scheduled.isEmpty())
            assertEquals(setOf(TriggerScheduling.scheduleName(daily.id)), queue.pending.keys)
            assertTrue(repository.triggers.single().isEnabled)
            assertTrue(TriggerScheduling.intervalName(daily.id) in queue.cancelled)
        }

    @Test
    fun intervalTriggerIgnoresPreservedWeekdayMaskWhileDailyStillHonorsIt() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val interval =
                trigger(type = Trigger.TRIGGER_TYPE_INTERVAL, time = 15).apply {
                    setWeekdays(0)
                }
            val daily =
                trigger(id = 2L, type = Trigger.TRIGGER_TYPE_SCHEDULE, time = 600).apply {
                    setWeekdays(0)
                }
            repository.triggers += listOf(interval, daily)

            service.runTriggerWork(interval.id, TriggerWorkKind.INTERVAL)
            assertEquals(listOf(task().id), scheduled.map { it.id })

            service.runTriggerWork(daily.id, TriggerWorkKind.SCHEDULE)
            assertEquals(listOf(task().id), scheduled.map { it.id })
        }

    @Test
    fun cancelTriggerCancelsBothScheduleNamesAndLegacyAlarmBoundary() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val daily = trigger(type = Trigger.TRIGGER_TYPE_SCHEDULE, time = 600)
            repository.triggers += daily
            service.queueSingleTrigger(daily)
            assertTrue(queue.pending.isNotEmpty())

            service.cancelTrigger(daily.id)

            assertTrue(queue.pending.isEmpty())
            assertTrue(TriggerScheduling.scheduleName(daily.id) in queue.cancelled)
            assertTrue(TriggerScheduling.intervalName(daily.id) in queue.cancelled)
        }

    @Test
    fun missingTargetRunDisablesTriggerAndCancelsWorkForBothKinds() =
        runBlocking {
            for (type in listOf(Trigger.TRIGGER_TYPE_SCHEDULE, Trigger.TRIGGER_TYPE_INTERVAL)) {
                val repository =
                    FakeDataRepository(tasks = mutableListOf(task(id = 2L)))
                val queue = FakeTriggerWorkQueue()
                val scheduled = mutableListOf<Task>()
                val service = service(repository, queue, scheduled)
                val orphan = trigger(type = type, target = 999L)
                repository.triggers += orphan
                service.queueSingleTrigger(orphan)
                assertEquals(1, queue.pending.size)

                val kind =
                    if (type == Trigger.TRIGGER_TYPE_INTERVAL) {
                        TriggerWorkKind.INTERVAL
                    } else {
                        TriggerWorkKind.SCHEDULE
                    }
                service.runTriggerWork(orphan.id, kind)

                assertTrue(scheduled.isEmpty())
                assertTrue(queue.pending.isEmpty())
                val stored = repository.triggers.single()
                assertFalse(stored.isEnabled)
                assertEquals(999L, stored.triggerTarget)
                assertEquals(2L, repository.tasks.single().id)
            }
        }

    @Test
    fun legacyAlarmDeliveryBeforeFirstImportStillRunsTrigger() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task()))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val daily = trigger(id = 1L, type = Trigger.TRIGGER_TYPE_SCHEDULE, time = 600)
            repository.triggers += daily

            service.deliver(daily.id)

            assertEquals(listOf(task().id), scheduled.map { it.id })
            val request = queue.pending.getValue(TriggerScheduling.scheduleName(daily.id)).request
            assertEquals(0L, request.workSpec.input.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
        }

    @Test
    fun delayedLegacyAlarmDeliveryAfterImportStartsZeroTasksAndCurrentGenerationStillRuns() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            service.queueSingleTrigger(oldTrigger)

            ConfigurationGeneration.advance(context)
            val importedTask = Task(5L).apply { title = "Imported task" }
            val importedTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_INTERVAL, target = 5L, time = 15)
            repository.tasks.clear()
            repository.tasks += importedTask
            repository.triggers.clear()
            repository.triggers += importedTrigger
            service.reconcileAfterImport(previousTriggerIds = listOf(5L))

            // Legacy AlarmManager PendingIntents carry no generation, so a delayed
            // delivery after the generation advance must not execute the reused ID.
            service.deliver(5L)

            assertTrue(scheduled.isEmpty())
            assertEquals(setOf(TriggerScheduling.intervalName(5L)), queue.pending.keys)

            // A delivery carrying the current generation is still accepted.
            service.deliver(5L, requestedGeneration = ConfigurationGeneration.current(context))

            assertEquals(listOf("Imported task"), scheduled.map { it.title })
        }

    @Test
    fun queueTriggerRecoversPendingCrashGenerationByReconcilingSchedules() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            service.queueSingleTrigger(oldTrigger)
            assertEquals(setOf(TriggerScheduling.scheduleName(5L)), queue.pending.keys)
            val oldGeneration =
                queue.pending
                    .getValue(TriggerScheduling.scheduleName(5L))
                    .request
                    .workSpec
                    .input
            assertEquals(0L, oldGeneration.getLong(TriggerWorker.CONFIG_GENERATION, -1L))

            val importedTask = Task(6L).apply { title = "Imported task" }
            val importedTrigger =
                trigger(id = 6L, type = Trigger.TRIGGER_TYPE_INTERVAL, target = 6L, time = 15)
            repository.tasks.clear()
            repository.tasks += importedTask
            repository.triggers.clear()
            repository.triggers += importedTrigger
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()

            service.queueTrigger()

            assertEquals(1L, ConfigurationGeneration.current(context))
            assertFalse(
                context
                    .getSharedPreferences(
                        ConfigurationGeneration.PREFERENCES_NAME,
                        Context.MODE_PRIVATE,
                    ).contains(ConfigurationGeneration.KEY_PENDING_GENERATION),
            )
            assertTrue("all" in queue.cancelled)
            assertEquals(setOf(TriggerScheduling.intervalName(6L)), queue.pending.keys)
            val recoveredInput =
                queue.pending
                    .getValue(TriggerScheduling.intervalName(6L))
                    .request.workSpec.input
            assertEquals(1L, recoveredInput.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
            assertTrue(scheduled.isEmpty())
        }

    @Test
    fun delayedLegacyAlarmDeliveryRecoversPendingCrashGenerationBeforeValidation() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()

            service.deliver(5L)

            assertTrue(scheduled.isEmpty())
            assertEquals(1L, ConfigurationGeneration.current(context))
            assertFalse(
                context
                    .getSharedPreferences(
                        ConfigurationGeneration.PREFERENCES_NAME,
                        Context.MODE_PRIVATE,
                    ).contains(ConfigurationGeneration.KEY_PENDING_GENERATION),
            )
        }

    @Test
    fun reconcileAfterImportRebuildsSchedulesAndOldRequestCannotRunReusedTriggerId() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            service.queueSingleTrigger(oldTrigger)
            val oldRequest =
                queue.pending
                    .getValue(TriggerScheduling.scheduleName(5L))
                    .request.workSpec.input
            assertEquals(0L, oldRequest.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
            ConfigurationGeneration.advance(context)
            val newTask = Task(5L).apply { title = "Imported task" }
            val importedInterval =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_INTERVAL, target = 5L, time = 15)
            val importedDaily =
                trigger(id = 6L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 600)
            val importedDisabled =
                trigger(id = 7L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, enabled = false)
            repository.tasks.clear()
            repository.tasks += newTask
            repository.triggers.clear()
            repository.triggers += listOf(importedInterval, importedDaily, importedDisabled)
            service.reconcileAfterImport(previousTriggerIds = listOf(5L, 8L))
            assertEquals(
                setOf(
                    TriggerScheduling.intervalName(5L),
                    TriggerScheduling.scheduleName(6L),
                ),
                queue.pending.keys,
            )
            assertTrue("all" in queue.cancelled)
            assertTrue(TriggerScheduling.scheduleName(5L) in queue.cancelled)
            assertTrue(TriggerScheduling.intervalName(8L) in queue.cancelled)
            assertTrue(TriggerScheduling.scheduleName(7L) in queue.cancelled)
            val intervalRequest = queue.pending.getValue(TriggerScheduling.intervalName(5L)).request
            val dailyRequest = queue.pending.getValue(TriggerScheduling.scheduleName(6L)).request
            val intervalInput = intervalRequest.workSpec.input
            val dailyInput = dailyRequest.workSpec.input
            assertEquals(1L, intervalInput.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
            assertEquals(1L, dailyInput.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
            assertTrue(TriggerScheduling.workerTag() in intervalRequest.tags)
            assertTrue(TriggerScheduling.workerTag() in dailyRequest.tags)

            val staleResult = dispatch(service, oldRequest)
            assertTrue(staleResult is ListenableWorker.Result.Failure)
            assertTrue(scheduled.isEmpty())

            val currentResult = dispatch(service, intervalInput)
            assertTrue(currentResult is ListenableWorker.Result.Success)
            assertEquals(listOf("Imported task"), scheduled.map { it.title })
        }

    @Test
    fun staleTriggerInstanceCannotRescheduleOldScheduleAfterImport() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            service.queueSingleTrigger(oldTrigger)
            assertEquals(
                setOf(TriggerScheduling.scheduleName(5L)),
                queue.pending.keys,
            )

            ConfigurationGeneration.advance(context)
            val newTask = Task(5L).apply { title = "Imported task" }
            val importedInterval =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_INTERVAL, target = 5L, time = 15)
            repository.tasks.clear()
            repository.tasks += newTask
            repository.triggers.clear()
            repository.triggers += importedInterval
            service.reconcileAfterImport(previousTriggerIds = listOf(5L))

            // The editor still holds the pre-import trigger object.
            service.queueSingleTrigger(oldTrigger)

            assertEquals(
                setOf(TriggerScheduling.intervalName(5L)),
                queue.pending.keys,
            )
            assertTrue(TriggerScheduling.scheduleName(5L) in queue.cancelled)
            val intervalInput =
                queue.pending
                    .getValue(TriggerScheduling.intervalName(5L))
                    .request.workSpec.input
            assertEquals(1L, intervalInput.getLong(TriggerWorker.CONFIG_GENERATION, -1L))
            val result =
                TriggerWorker.dispatch(
                    inputData = intervalInput,
                    currentGeneration = ConfigurationGeneration.current(context),
                ) { triggerId, kind -> service.runTriggerWork(triggerId, kind) }
            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(listOf("Imported task"), scheduled.map { it.title })
        }

    @Test
    fun staleTriggerInstanceForRemovedTriggerDoesNotRecreateWork() =
        runBlocking {
            val oldTask = Task(5L).apply { title = "Old task" }
            val oldTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository = FakeDataRepository(tasks = mutableListOf(oldTask), triggers = mutableListOf(oldTrigger))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            service.queueSingleTrigger(oldTrigger)

            ConfigurationGeneration.advance(context)
            repository.triggers.clear()
            service.reconcileAfterImport(previousTriggerIds = listOf(5L))
            service.queueSingleTrigger(oldTrigger)

            assertTrue(queue.pending.isEmpty())
            val staleInput =
                Data
                    .Builder()
                    .putLong(TriggerWorker.TRIGGER_ID, 5L)
                    .build()
            val result =
                TriggerWorker.dispatch(
                    inputData = staleInput,
                    currentGeneration = ConfigurationGeneration.current(context),
                ) { triggerId, kind -> service.runTriggerWork(triggerId, kind) }
            assertTrue(result is ListenableWorker.Result.Failure)
            assertTrue(scheduled.isEmpty())
        }

    @Test
    fun startupReconciliationFailureKeepsDurableMarkerAndLaterStartupRetries() =
        runBlocking {
            val task = task(5L).apply { title = "Imported task" }
            val importedTrigger =
                trigger(id = 5L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 5L, time = 630)
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task),
                    triggers = mutableListOf(importedTrigger),
                )
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                queue.cancelAllFailure = IllegalStateException("scheduler unavailable")
                scheduleStartupConfigurationRecovery(context, { service }, scope)!!.join()

                assertEquals(1L, ConfigurationGeneration.current(context))
                assertTrue(ConfigurationGeneration.isReconciliationPending(context))
                assertTrue(queue.pending.isEmpty())

                // Process death before the coroutine ran, or a swallowed
                // reconciliation failure, leaves the durable marker for retry.
                queue.cancelAllFailure = null
                scheduleStartupConfigurationRecovery(context, { service }, scope)!!.join()

                assertFalse(ConfigurationGeneration.isReconciliationPending(context))
                assertEquals(
                    setOf(TriggerScheduling.scheduleName(5L)),
                    queue.pending.keys,
                )
                assertEquals(
                    1L,
                    queue.pending
                        .getValue(TriggerScheduling.scheduleName(5L))
                        .request.workSpec.input
                        .getLong(TriggerWorker.CONFIG_GENERATION, -1L),
                )

                // Marker cleared: a later startup performs no repeat rebuild.
                val cancelledBefore = queue.cancelled.size
                assertEquals(
                    null,
                    scheduleStartupConfigurationRecovery(context, { service }, scope),
                )
                assertEquals(cancelledBefore, queue.cancelled.size)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun asyncStartupRecoveryRunsMarkerChecksAndReconcilesWithoutBlockingCaller() =
        runBlocking {
            val task = task(6L).apply { title = "Imported async task" }
            val importedTrigger =
                trigger(id = 6L, type = Trigger.TRIGGER_TYPE_SCHEDULE, target = 6L, time = 630)
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task),
                    triggers = mutableListOf(importedTrigger),
                )
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            context
                .getSharedPreferences(
                    ConfigurationGeneration.PREFERENCES_NAME,
                    Context.MODE_PRIVATE,
                ).edit()
                .putLong(ConfigurationGeneration.KEY_GENERATION, 0L)
                .putLong(ConfigurationGeneration.KEY_PENDING_GENERATION, 1L)
                .commit()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                launchStartupConfigurationRecovery(context, { service }, scope).join()

                assertEquals(1L, ConfigurationGeneration.current(context))
                assertFalse(ConfigurationGeneration.isReconciliationPending(context))
                assertEquals(
                    setOf(TriggerScheduling.scheduleName(6L)),
                    queue.pending.keys,
                )
            } finally {
                scope.cancel()
            }

            // With no marker the trigger service must not be constructed.
            val constructed = AtomicBoolean(false)
            val emptyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                launchStartupConfigurationRecovery(
                    context,
                    {
                        constructed.set(true)
                        service
                    },
                    emptyScope,
                ).join()
                assertFalse(constructed.get())
            } finally {
                emptyScope.cancel()
            }
        }

    @Test
    fun asyncStartupRecoveryContainsUnexpectedMarkerFailures() =
        runBlocking {
            val failures = Collections.synchronizedList(mutableListOf<Throwable>())
            val failingContext =
                object : ContextWrapper(context) {
                    override fun getApplicationContext(): Context = this

                    override fun getSharedPreferences(
                        name: String?,
                        mode: Int,
                    ): SharedPreferences {
                        if (name == ConfigurationGeneration.PREFERENCES_NAME) {
                            throw IOException("unexpected marker storage failure")
                        }
                        return super.getSharedPreferences(name, mode)
                    }
                }
            val constructed = AtomicBoolean(false)
            val handler = CoroutineExceptionHandler { _, failure -> failures += failure }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + handler)
            try {
                launchStartupConfigurationRecovery(
                    failingContext,
                    {
                        constructed.set(true)
                        service(
                            FakeDataRepository(),
                            FakeTriggerWorkQueue(),
                            mutableListOf(),
                        )
                    },
                    scope,
                ).join()

                assertTrue(failures.isEmpty())
                assertFalse(constructed.get())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun cancelTriggerIfStillDetachedSkipsRetargetedEnabledTrigger() =
        runBlocking {
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task(10L), task(20L)),
                    triggers = mutableListOf(trigger(id = 7L, target = 20L)),
                )
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val trigger = repository.triggers.single()
            service.queueSingleTrigger(trigger)
            val cancelledBefore = queue.cancelled.toList()

            service.cancelTriggerIfStillDetached(trigger.id)

            assertTrue(queue.pending.isNotEmpty())
            assertEquals(cancelledBefore, queue.cancelled)
        }

    @Test
    fun cancelTriggerIfStillDetachedCancelsDetachedTriggerWork() =
        runBlocking {
            val repository = FakeDataRepository(tasks = mutableListOf(task(10L)))
            val queue = FakeTriggerWorkQueue()
            val scheduled = mutableListOf<Task>()
            val service = service(repository, queue, scheduled)
            val trigger = trigger(id = 7L, target = 10L, enabled = true)
            repository.triggers += trigger
            service.queueSingleTrigger(trigger)
            assertTrue(queue.pending.isNotEmpty())
            repository.updateTrigger(
                trigger.duplicate().apply {
                    isEnabled = false
                    triggerTarget = Trigger.TRIGGER_ID_DOESNTEXIST
                },
            )

            service.cancelTriggerIfStillDetached(trigger.id)

            assertTrue(queue.pending.isEmpty())
            assertTrue(TriggerScheduling.scheduleName(trigger.id) in queue.cancelled)
            assertTrue(TriggerScheduling.intervalName(trigger.id) in queue.cancelled)
        }
}
