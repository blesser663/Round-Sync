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
        val cancelledIds = mutableListOf<Long>()

        override suspend fun queueTrigger() {
            queueCalls++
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
            assertEquals(listOf(existing), viewModel.state.value.triggers)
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
