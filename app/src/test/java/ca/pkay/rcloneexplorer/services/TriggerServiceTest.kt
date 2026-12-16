package ca.pkay.rcloneexplorer.services

import ca.pkay.rcloneexplorer.FakeDataRepository
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Services.TriggerRunCoordinator
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerServiceTest {
    private fun trigger(
        id: Long = 1L,
        enabled: Boolean = true,
    ): Trigger =
        Trigger(id).apply {
            title = "Trigger"
            isEnabled = enabled
            type = Trigger.TRIGGER_TYPE_SCHEDULE
            triggerTarget = 10L
        }

    @Test
    fun failedTriggerRunStillReschedulesNextOccurrence() =
        runBlocking {
            val repository = FakeDataRepository(triggers = mutableListOf(trigger()))
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { throw IllegalStateException("sync scheduling failed") },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                )

            val failure = runCatching { coordinator.run(1L) }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertEquals(1, rescheduled.size)
            assertEquals(1L, rescheduled.single().id)
            assertTrue(cancelled.isEmpty())
        }

    @Test
    fun cancelledTriggerRunStillReschedulesNextOccurrence() =
        runBlocking {
            val repository = FakeDataRepository(triggers = mutableListOf(trigger()))
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { throw CancellationException("worker cancelled") },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                )

            val failure = runCatching { coordinator.run(1L) }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals(1, rescheduled.size)
            assertEquals(1L, rescheduled.single().id)
            assertTrue(cancelled.isEmpty())
        }

    @Test
    fun triggerDisabledDuringRunIsCancelledInsteadOfRescheduled() =
        runBlocking {
            val repository = FakeDataRepository(triggers = mutableListOf(trigger()))
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = {
                        repository.triggers.single().isEnabled = false
                    },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                )

            coordinator.run(1L)

            assertTrue(rescheduled.isEmpty())
            assertEquals(listOf(1L), cancelled)
        }

    @Test
    fun triggerEditedDuringRunReschedulesLatestState() =
        runBlocking {
            val repository = FakeDataRepository(triggers = mutableListOf(trigger()))
            val rescheduled = mutableListOf<Trigger>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = {
                        repository.triggers.single().apply {
                            time = 615
                            type = Trigger.TRIGGER_TYPE_SCHEDULE
                        }
                    },
                    reschedule = { rescheduled += it.duplicate() },
                    cancel = { throw AssertionError("must not cancel") },
                )

            coordinator.run(1L)

            assertEquals(1, rescheduled.size)
            assertEquals(615, rescheduled.single().time)
        }

    @Test
    fun triggerDeletedDuringRunIsCancelledInsteadOfRescheduled() =
        runBlocking {
            val repository = FakeDataRepository(triggers = mutableListOf(trigger()))
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { repository.triggers.clear() },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                )

            coordinator.run(1L)

            assertTrue(rescheduled.isEmpty())
            assertEquals(listOf(1L), cancelled)
        }

    @Test
    fun staleDeliveredScheduleRequestAfterEditIsCancelledWithoutExecuting() =
        runBlocking {
            val repository =
                FakeDataRepository(
                    triggers =
                        mutableListOf(
                            trigger().apply { type = Trigger.TRIGGER_TYPE_INTERVAL },
                        ),
                )
            var executed = false
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val cancelledStale = mutableListOf<Pair<Long, TriggerWorkKind>>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { executed = true },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                    cancelStale = { id, kind -> cancelledStale += id to kind },
                )

            coordinator.run(1L, TriggerWorkKind.SCHEDULE)

            assertFalse(executed)
            assertTrue(rescheduled.isEmpty())
            assertTrue(cancelled.isEmpty())
            assertEquals(listOf(1L to TriggerWorkKind.SCHEDULE), cancelledStale)
        }

    @Test
    fun staleDeliveredIntervalRequestAfterEditIsCancelledWithoutExecuting() =
        runBlocking {
            val repository =
                FakeDataRepository(
                    triggers = mutableListOf(trigger().apply { type = Trigger.TRIGGER_TYPE_SCHEDULE }),
                )
            var executed = false
            val rescheduled = mutableListOf<Trigger>()
            val cancelled = mutableListOf<Long>()
            val cancelledStale = mutableListOf<Pair<Long, TriggerWorkKind>>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { executed = true },
                    reschedule = { rescheduled += it },
                    cancel = { cancelled += it },
                    cancelStale = { id, kind -> cancelledStale += id to kind },
                )

            coordinator.run(1L, TriggerWorkKind.INTERVAL)

            assertFalse(executed)
            assertTrue(rescheduled.isEmpty())
            assertTrue(cancelled.isEmpty())
            assertEquals(listOf(1L to TriggerWorkKind.INTERVAL), cancelledStale)
        }

    @Test
    fun missingOrDisabledTriggerIsCancelledWithoutExecuting() =
        runBlocking {
            val repository =
                FakeDataRepository(
                    triggers = mutableListOf(trigger(id = 2L, enabled = false)),
                )
            var executed = false
            val cancelled = mutableListOf<Long>()
            val coordinator =
                TriggerRunCoordinator(
                    repository = repository,
                    executeTrigger = { executed = true },
                    reschedule = { throw AssertionError("must not reschedule") },
                    cancel = { cancelled += it },
                )

            coordinator.run(1L)
            coordinator.run(2L)

            assertFalse(executed)
            assertEquals(listOf(1L, 2L), cancelled)
        }
}
