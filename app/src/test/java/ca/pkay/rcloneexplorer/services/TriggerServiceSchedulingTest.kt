package ca.pkay.rcloneexplorer.services

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Services.TriggerScheduling
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import ca.pkay.rcloneexplorer.Services.TriggerWorkQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TriggerServiceSchedulingTest {
    private data class PendingRequest(
        val periodic: Boolean,
        val request: WorkRequest,
    )

    private class FakeTriggerWorkQueue : TriggerWorkQueue {
        val pending = linkedMapOf<String, PendingRequest>()
        val cancelled = mutableListOf<String>()
        var runningKind: TriggerWorkKind? = null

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

        override suspend fun runningWorkKind(triggerId: Long): TriggerWorkKind? = runningKind
    }

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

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
}
