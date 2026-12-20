package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Agent3TriggerEditorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class CountingTriggerRepository(
        val delegate: FakeDataRepository,
    ) : DataRepository by delegate {
        var createCalls = 0
        var updateCalls = 0

        override suspend fun createTrigger(
            trigger: Trigger,
            withId: Boolean,
        ): Trigger {
            createCalls += 1
            return delegate.createTrigger(trigger, withId)
        }

        override suspend fun createTriggerIfTargetExists(
            trigger: Trigger,
            withId: Boolean,
        ): Trigger? {
            createCalls += 1
            return delegate.createTriggerIfTargetExists(trigger, withId)
        }

        override suspend fun updateTrigger(trigger: Trigger): Int {
            updateCalls += 1
            return delegate.updateTrigger(trigger)
        }
    }

    @Test
    fun createsScheduleTriggerWithWeekdaysAndQueuesIt() =
        runTest {
            val task = Task(4).apply { title = "Backup" }
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            val queued = mutableListOf<Trigger>()
            val viewModel =
                TriggerEditorViewModel(
                    repository = repository,
                    triggerId = 0L,
                    queueTrigger = { queued += it },
                )
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertFalse(loaded.loading)
            assertTrue(loaded.enabled)
            assertEquals(Trigger.TRIGGER_TYPE_SCHEDULE, loaded.type)
            assertEquals(0b01111111, loaded.weekdaysMask)
            assertEquals(4L, loaded.targetTaskId)

            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.trigger_save_notitle,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
            assertTrue(repository.triggers.isEmpty())

            viewModel.setTitle("Nightly")
            viewModel.setTimeOfDay(2, 30)
            viewModel.setWeekday(Trigger.TRIGGER_DAY_SUN, false)
            viewModel.setWeekday(Trigger.TRIGGER_DAY_MON, true)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = repository.triggers.single()
            assertEquals("Nightly", saved.title)
            assertTrue(saved.isEnabled)
            assertEquals(Trigger.TRIGGER_TYPE_SCHEDULE, saved.type)
            assertEquals(150, saved.time)
            assertEquals(4L, saved.triggerTarget)
            assertFalse(saved.isEnabledAtDay(Trigger.TRIGGER_DAY_SUN))
            assertTrue(saved.isEnabledAtDay(Trigger.TRIGGER_DAY_MON))
            assertEquals(1, queued.size)
            assertEquals(saved.id, queued.single().id)
        }

    @Test
    fun intervalSelectionNormalizesLegacyValuesAndPersists() =
        runTest {
            val task = Task(1).apply { title = "Task" }
            val repository = FakeDataRepository(tasks = mutableListOf(task))
            val viewModel = TriggerEditorViewModel(repository, 0L, {})
            advanceUntilIdle()

            viewModel.setTitle("Interval")
            viewModel.setType(Trigger.TRIGGER_TYPE_INTERVAL)
            advanceUntilIdle()
            assertEquals(Trigger.TRIGGER_TYPE_INTERVAL, viewModel.state.value.type)
            assertEquals(60, viewModel.state.value.time)

            viewModel.setIntervalMinutes(15)
            assertEquals(15, viewModel.state.value.time)
            viewModel.setIntervalMinutes(99)
            assertEquals(15, viewModel.state.value.time)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val saved = repository.triggers.single()
            assertEquals(Trigger.TRIGGER_TYPE_INTERVAL, saved.type)
            assertEquals(15, saved.time)
        }

    @Test
    fun existingTriggerLoadsUpdatesAndMissingTriggerEmitsNotFound() =
        runTest {
            val task = Task(8).apply { title = "Task" }
            val existing =
                Trigger(12).apply {
                    title = "Old"
                    isEnabled = false
                    type = Trigger.TRIGGER_TYPE_INTERVAL
                    time = 90
                    triggerTarget = 999L
                    setWeekdays(0b00000001)
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(task),
                    triggers = mutableListOf(existing),
                )
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(repository, 12L, { queued += it })
            advanceUntilIdle()
            val loaded = viewModel.state.value
            assertTrue(loaded.existingTrigger)
            assertEquals("Old", loaded.title)
            assertFalse(loaded.enabled)
            assertEquals(Trigger.TRIGGER_TYPE_INTERVAL, loaded.type)
            assertEquals(60, loaded.time)
            assertEquals(0L, loaded.targetTaskId)
            assertEquals(0b00000001, loaded.weekdaysMask)

            viewModel.setTitle("New")
            viewModel.setTargetTask(8L)
            viewModel.setEnabled(true)
            viewModel.setIntervalMinutes(120)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val updated = repository.triggers.single()
            assertEquals(12L, updated.id)
            assertEquals("New", updated.title)
            assertTrue(updated.isEnabled)
            assertEquals(120, updated.time)
            assertEquals(8L, updated.triggerTarget)
            assertEquals(1, queued.size)

            val missing = TriggerEditorViewModel(repository, 404L, {})
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.NotFound, missing.effects.first())
            assertFalse(missing.state.value.loading)
            assertNull(repository.triggers.firstOrNull { it.id == 404L })
        }

    @Test
    fun orphanTriggerChangingTitleNeverSelectsRemainingTaskAndRequiresExplicitReplacement() =
        runTest {
            val remaining = Task(8).apply { title = "Remaining" }
            val orphan =
                Trigger(12).apply {
                    title = "Legacy orphan"
                    isEnabled = false
                    type = Trigger.TRIGGER_TYPE_SCHEDULE
                    time = 600
                    triggerTarget = 999L
                }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(remaining),
                    triggers = mutableListOf(orphan),
                )
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(repository, 12L, { queued += it })
            advanceUntilIdle()

            val loaded = viewModel.state.value
            assertEquals(0L, loaded.targetTaskId)
            assertFalse(loaded.existingTrigger && loaded.targetTaskId == remaining.id)

            viewModel.setTitle("Renamed orphan")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val renamed = repository.triggers.single()
            assertEquals("Renamed orphan", renamed.title)
            assertEquals(999L, renamed.triggerTarget)
            assertFalse(renamed.isEnabled)
            assertFalse(renamed.triggerTarget == remaining.id)
            assertEquals(1, queued.size)
            assertFalse(queued.single().isEnabled)
            assertEquals(999L, queued.single().triggerTarget)

            viewModel.setEnabled(true)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.trigger_save_notasks,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
            assertEquals(1, queued.size)
            assertFalse(repository.triggers.single().isEnabled)
            assertEquals(999L, repository.triggers.single().triggerTarget)

            viewModel.setTargetTask(remaining.id)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val retargeted = repository.triggers.single()
            assertEquals(remaining.id, retargeted.triggerTarget)
            assertTrue(retargeted.isEnabled)
            assertEquals(2, queued.size)
            assertEquals(remaining.id, queued.last().triggerTarget)
            assertTrue(queued.last().isEnabled)
        }

    @Test
    fun doubleSaveWhileQueueTriggerSuspendedWritesQueuesAndFinishesOnce() =
        runTest {
            val task = Task(4).apply { title = "Backup" }
            val repository = CountingTriggerRepository(FakeDataRepository(tasks = mutableListOf(task)))
            val queueStarted = CompletableDeferred<Unit>()
            val releaseQueue = CompletableDeferred<Unit>()
            val queued = mutableListOf<Trigger>()
            val effects = mutableListOf<TriggerEditorViewModel.Effect>()
            val viewModel =
                TriggerEditorViewModel(
                    repository = repository,
                    triggerId = 0L,
                    queueTrigger = { trigger ->
                        queued += trigger
                        queueStarted.complete(Unit)
                        releaseQueue.await()
                    },
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.effects.collect { effects += it }
            }
            advanceUntilIdle()
            viewModel.setTitle("Nightly")

            viewModel.save()
            advanceUntilIdle()
            assertTrue(queueStarted.isCompleted)
            assertTrue("Save must stay in progress while scheduling is suspended", viewModel.state.value.saving)
            assertTrue(viewModel.state.value.existingTrigger)
            assertEquals(1, repository.createCalls)
            assertEquals(0, repository.updateCalls)
            assertEquals(1, queued.size)

            viewModel.save()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.saving)
            assertEquals(1, repository.createCalls)
            assertEquals(0, repository.updateCalls)
            assertEquals(1, queued.size)
            assertEquals(1, repository.delegate.triggers.size)
            assertTrue(effects.isEmpty())

            releaseQueue.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.state.value.saving)
            assertEquals(1, repository.createCalls)
            assertEquals(0, repository.updateCalls)
            assertEquals(1, queued.size)
            assertEquals(1, repository.delegate.triggers.size)
            assertEquals(listOf<TriggerEditorViewModel.Effect>(TriggerEditorViewModel.Effect.Finished), effects)
        }

    @Test
    fun schedulingFailurePreservesCreatedTriggerAndRetryDoesNotDuplicate() =
        runTest {
            val task = Task(5).apply { title = "Backup" }
            val repository = CountingTriggerRepository(FakeDataRepository(tasks = mutableListOf(task)))
            var failScheduling = true
            val queued = mutableListOf<Trigger>()
            val effects = mutableListOf<TriggerEditorViewModel.Effect>()
            val viewModel =
                TriggerEditorViewModel(repository, 0L) { trigger ->
                    queued += trigger
                    if (failScheduling) error("scheduling unavailable")
                }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.effects.collect { effects += it }
            }
            advanceUntilIdle()
            viewModel.setTitle("Retry schedule")

            viewModel.save()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.saving)
            assertTrue(
                "Created trigger must be retained after scheduling failure",
                viewModel.state.value.existingTrigger,
            )
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            assertEquals(1, repository.createCalls)
            assertEquals(0, repository.updateCalls)
            assertEquals(1, queued.size)
            val createdId =
                repository
                    .delegate
                    .triggers
                    .single()
                    .id
            assertEquals(createdId, queued.single().id)
            assertEquals(
                listOf<TriggerEditorViewModel.Effect>(
                    TriggerEditorViewModel.Effect.ValidationError(R.string.operation_failed),
                ),
                effects,
            )

            failScheduling = false
            viewModel.save()
            advanceUntilIdle()
            assertFalse(viewModel.state.value.saving)
            assertEquals(1, repository.createCalls)
            assertEquals(1, repository.updateCalls)
            assertEquals(2, queued.size)
            assertEquals(createdId, queued.last().id)
            assertEquals(1, repository.delegate.triggers.size)
            assertEquals(
                listOf<TriggerEditorViewModel.Effect>(
                    TriggerEditorViewModel.Effect.ValidationError(R.string.operation_failed),
                    TriggerEditorViewModel.Effect.Finished,
                ),
                effects,
            )
        }

    @Test
    fun saveWithoutTasksEmitsValidationError() =
        runTest {
            val repository = FakeDataRepository()
            val viewModel = TriggerEditorViewModel(repository, 0L, {})
            advanceUntilIdle()
            viewModel.setTitle("No target")
            viewModel.save()
            advanceUntilIdle()
            assertEquals(
                R.string.trigger_save_notasks,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError)
                    .messageRes,
            )
            assertTrue(repository.triggers.isEmpty())
        }
}
