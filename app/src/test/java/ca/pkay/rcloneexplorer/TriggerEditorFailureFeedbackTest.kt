package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TriggerEditorFailureFeedbackTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FailingTriggerRepository(
        val delegate: FakeDataRepository,
    ) : DataRepository by delegate {
        var failAllTasks = false
        var failCreate = false
        var failUpdate = false

        override suspend fun allTasks(): List<Task> {
            if (failAllTasks) error("database read failed")
            return delegate.allTasks()
        }

        override suspend fun createTrigger(
            trigger: Trigger,
            withId: Boolean,
        ): Trigger {
            if (failCreate) error("database insert failed")
            return delegate.createTrigger(trigger, withId)
        }

        override suspend fun createTriggerIfTargetExists(
            trigger: Trigger,
            withId: Boolean,
        ): Trigger? {
            if (failCreate) error("database insert failed")
            return delegate.createTriggerIfTargetExists(trigger, withId)
        }

        override suspend fun updateTrigger(trigger: Trigger): Int {
            if (failUpdate) error("database update failed")
            return delegate.updateTrigger(trigger)
        }
    }

    @Test
    fun loadFailureLeavesTriggerEditorUsableWithInlineError() =
        runTest {
            val failing = FailingTriggerRepository(FakeDataRepository())
            failing.failAllTasks = true
            val viewModel = TriggerEditorViewModel(failing, 0L, {})
            advanceUntilIdle()

            val state = viewModel.state.value
            assertFalse("A failed load must not leave the editor stuck on loading", state.loading)
            assertFalse(state.saving)
            assertEquals(R.string.operation_failed, state.errorMessageRes)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
        }

    @Test
    fun saveFailureClearsSavingReportsErrorAndRetrySucceeds() =
        runTest {
            val task = Task(4).apply { title = "Backup" }
            val failing = FailingTriggerRepository(FakeDataRepository(tasks = mutableListOf(task)))
            failing.failCreate = true
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(failing, 0L, { queued += it })
            advanceUntilIdle()

            viewModel.setTitle("Nightly")
            viewModel.save()
            advanceUntilIdle()

            val failed = viewModel.state.value
            assertFalse("A failed save must re-enable the editor", failed.saving)
            assertFalse(failed.loading)
            assertEquals(R.string.operation_failed, failed.errorMessageRes)
            assertEquals("Nightly", failed.title)
            assertEquals(
                R.string.operation_failed,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
            assertTrue(failing.delegate.triggers.isEmpty())
            assertTrue(queued.isEmpty())

            failing.failCreate = false
            viewModel.save()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.saving)
            assertNull(viewModel.state.value.errorMessageRes)
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = failing.delegate.triggers.single()
            assertEquals("Nightly", saved.title)
            assertEquals(4L, saved.triggerTarget)
            assertEquals(listOf(saved.id), queued.map { it.id })
        }

    @Test
    fun queueFailureAfterCreateAllowsRetryWithoutDuplicateTrigger() =
        runTest {
            val task = Task(4).apply { title = "Backup" }
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            var failQueue = true
            val queued = mutableListOf<Trigger>()
            val viewModel =
                TriggerEditorViewModel(
                    repository = repository,
                    triggerId = 0L,
                    queueTrigger = { trigger ->
                        if (failQueue) error("queue failed")
                        queued += trigger
                    },
                )
            advanceUntilIdle()

            viewModel.setTitle("Nightly")
            viewModel.save()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.saving)
            assertTrue(viewModel.state.value.existingTrigger)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertTrue(viewModel.effects.first() is TriggerEditorViewModel.Effect.ValidationError)
            assertEquals(1, repository.triggers.size)
            assertTrue(queued.isEmpty())

            failQueue = false
            viewModel.save()
            advanceUntilIdle()
            assertNull(viewModel.state.value.errorMessageRes)
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            assertEquals(1, repository.triggers.size)
            assertEquals(repository.triggers.single().id, queued.single().id)
        }

    @Test
    fun validationFailureClearsPreviousOperationError() =
        runTest {
            val task = Task(4).apply { title = "Backup" }
            val failing = FailingTriggerRepository(FakeDataRepository(tasks = mutableListOf(task)))
            failing.failUpdate = true
            val existing =
                Trigger(3).apply {
                    title = "Nightly"
                    triggerTarget = 4L
                }
            failing.delegate.triggers += existing
            val viewModel = TriggerEditorViewModel(failing, 3L, {})
            advanceUntilIdle()

            viewModel.setTitle("Updated")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertTrue(viewModel.effects.first() is TriggerEditorViewModel.Effect.ValidationError)

            viewModel.setTitle("")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(R.string.trigger_save_notitle, viewModel.state.value.validationMessageRes)
            assertNull(viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.trigger_save_notitle,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
        }
}
