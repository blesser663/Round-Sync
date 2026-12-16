package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TriggerViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeScheduler : TriggerScheduler {
        var queueCalls = 0
        val queued = mutableListOf<Trigger>()
        val cancelledIds = mutableListOf<Long>()

        override suspend fun queueTrigger() {
            queueCalls++
        }

        override suspend fun queueSingleTrigger(trigger: Trigger) {
            queued += trigger
        }

        override fun cancelTrigger(triggerId: Long) {
            cancelledIds += triggerId
        }
    }

    private fun trigger(id: Long) =
        Trigger(id).apply {
            title = "Nightly"
            triggerTarget = 7L
            time = 120
            type = Trigger.TRIGGER_TYPE_INTERVAL
            setWeekdays(0b00010101)
        }

    @Test
    fun toggleCopyAndDeleteRouteThroughSchedulerAndState() =
        runTest {
            val task = Task(7).apply { title = "Backup" }
            val original = trigger(1)
            val repository = FakeDataRepository(tasks = mutableListOf(task), triggers = mutableListOf(original))
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.hasTasks)
            assertEquals(mapOf(7L to "Backup"), viewModel.state.value.taskTitles)

            viewModel.setTriggerEnabled(original, false)
            advanceUntilIdle()
            assertFalse(repository.triggers.single().isEnabled)
            assertFalse(
                viewModel.state.value.triggers
                    .single()
                    .isEnabled,
            )
            assertEquals(listOf(1L), scheduler.cancelledIds)

            viewModel.setTriggerEnabled(
                viewModel.state.value.triggers
                    .single(),
                true,
            )
            advanceUntilIdle()
            assertTrue(repository.triggers.single().isEnabled)
            assertEquals(1, scheduler.queueCalls)

            val copy = original.duplicate(newId = 0).apply { title = "Nightly copy" }
            viewModel.copyTrigger(copy)
            advanceUntilIdle()
            assertEquals(2, viewModel.state.value.triggers.size)
            assertEquals(
                "Nightly copy",
                viewModel.state.value.triggers
                    .last()
                    .title,
            )

            val added =
                viewModel.state.value.triggers
                    .last()
            assertEquals(1, scheduler.queued.size)
            assertEquals(added.id, scheduler.queued.single().id)
            assertTrue(scheduler.queued.single().isEnabled)
            assertEquals("Nightly copy", scheduler.queued.single().title)
            viewModel.deleteTrigger(added)
            advanceUntilIdle()
            assertEquals(
                listOf(1L),
                viewModel.state.value.triggers
                    .map { it.id },
            )
            assertEquals(1L, repository.triggers.single().id)
            assertEquals(listOf(1L, added.id), scheduler.cancelledIds)
        }

    @Test
    fun copyDisabledTriggerKeepsItDisabledWithoutQueueingWork() =
        runTest {
            val task = Task(7).apply { title = "Backup" }
            val original = trigger(1).apply { isEnabled = false }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task),
                    triggers = mutableListOf(original),
                )
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.copyTrigger(original.duplicate(newId = 0).apply { title = "Disabled copy" })
            advanceUntilIdle()

            val copy =
                viewModel.state.value.triggers
                    .singleOrNull()
            assertEquals("Disabled copy", copy?.title)
            assertFalse(copy!!.isEnabled)
            assertTrue(scheduler.queued.isEmpty())
            assertTrue(scheduler.cancelledIds.isEmpty())
        }

    @Test
    fun copyEnabledOrphanTriggerStaysDisabledWithoutQueueingWork() =
        runTest {
            val remaining = Task(7).apply { title = "Backup" }
            val orphan =
                trigger(1).apply {
                    triggerTarget = 99L
                    isEnabled = true
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(remaining),
                    triggers = mutableListOf(orphan),
                )
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.copyTrigger(orphan.duplicate(newId = 0).apply { title = "Orphan copy" })
            advanceUntilIdle()

            val copy =
                viewModel.state.value.triggers
                    .singleOrNull()
            assertEquals("Orphan copy", copy?.title)
            assertEquals(99L, copy?.triggerTarget)
            assertFalse(copy!!.isEnabled)
            assertTrue(scheduler.queued.isEmpty())
            assertEquals(7L, repository.tasks.single().id)
        }

    @Test
    fun refreshDisablesAndCancelsEnabledOrphanTriggersWithoutRetargeting() =
        runTest {
            val remaining = Task(7).apply { title = "Backup" }
            val orphanEnabled =
                trigger(2).apply {
                    triggerTarget = 99L
                    isEnabled = true
                }
            val orphanDisabled =
                trigger(4).apply {
                    triggerTarget = 99L
                    isEnabled = false
                }
            val valid = trigger(3).apply { triggerTarget = 7L }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(remaining),
                    triggers = mutableListOf(orphanEnabled, valid, orphanDisabled),
                )
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()

            val storedOrphan = repository.triggers.single { it.id == 2L }
            assertFalse(storedOrphan.isEnabled)
            assertEquals(99L, storedOrphan.triggerTarget)
            assertTrue(repository.triggers.single { it.id == 3L }.isEnabled)
            assertEquals(7L, repository.triggers.single { it.id == 3L }.triggerTarget)
            assertFalse(repository.triggers.single { it.id == 4L }.isEnabled)
            assertEquals(99L, repository.triggers.single { it.id == 4L }.triggerTarget)
            assertEquals(listOf(2L, 4L), scheduler.cancelledIds)
            assertFalse(
                viewModel.state.value.triggers
                    .single { it.id == 2L }
                    .isEnabled,
            )
            assertEquals(0, scheduler.queueCalls)
        }

    @Test
    fun enablingOrphanTriggerRequiresExplicitRetargeting() =
        runTest {
            val remaining = Task(7).apply { title = "Backup" }
            val orphan =
                trigger(2).apply {
                    triggerTarget = 99L
                    isEnabled = false
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(remaining),
                    triggers = mutableListOf(orphan),
                )
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)
            viewModel.refresh()
            advanceUntilIdle()

            viewModel.setTriggerEnabled(orphan, true)
            advanceUntilIdle()

            val stored = repository.triggers.single()
            assertFalse(stored.isEnabled)
            assertEquals(99L, stored.triggerTarget)
            assertEquals(0, scheduler.queueCalls)
            assertTrue(2L in scheduler.cancelledIds)
            assertFalse(
                viewModel.state.value.triggers
                    .single()
                    .isEnabled,
            )
        }

    @Test
    fun refreshWithoutTasksCancelsExistingTriggers() =
        runTest {
            val existing = trigger(3)
            val repository = FakeDataRepository(triggers = mutableListOf(existing))
            val scheduler = FakeScheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.hasTasks)
            assertEquals(listOf(3L), scheduler.cancelledIds)
            assertFalse(
                viewModel.state.value.triggers
                    .single()
                    .isEnabled,
            )
            assertFalse(repository.triggers.single().isEnabled)
            assertEquals(existing.triggerTarget, repository.triggers.single().triggerTarget)
        }

    @Test
    fun deleteRemovesRepositoryRowBeforeCancellingScheduledWork() =
        runTest {
            val existing = trigger(9)
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7).apply { title = "Backup" }),
                    triggers = mutableListOf(existing),
                )
            var remainingAtCancel: List<Trigger>? = null
            val scheduler =
                object : TriggerScheduler {
                    override suspend fun queueTrigger() = Unit

                    override suspend fun queueSingleTrigger(trigger: Trigger) = Unit

                    override fun cancelTrigger(triggerId: Long) {
                        remainingAtCancel = repository.triggers.toList()
                    }
                }
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.deleteTrigger(existing)
            advanceUntilIdle()

            assertTrue(remainingAtCancel!!.isEmpty())
            assertTrue(repository.triggers.isEmpty())
        }
}
