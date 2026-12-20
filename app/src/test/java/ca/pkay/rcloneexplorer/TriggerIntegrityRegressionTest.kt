package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.data.TriggerListSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TriggerIntegrityRegressionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class Scheduler : TriggerScheduler {
        var queueCalls = 0
        val queued = mutableListOf<Trigger>()
        val cancelled = mutableListOf<Long>()
        var onQueue: (suspend () -> Unit)? = null

        override suspend fun queueTrigger() {
            queueCalls++
            onQueue?.invoke()
        }

        override suspend fun queueSingleTrigger(trigger: Trigger) {
            queued += trigger
        }

        override fun cancelTrigger(triggerId: Long) {
            cancelled += triggerId
        }
    }

    private fun nightly() =
        Trigger(2).apply {
            title = "Nightly"
            triggerTarget = 7L
            time = 120
            type = Trigger.TRIGGER_TYPE_SCHEDULE
        }

    @Test
    fun staleRowTogglePreservesNewerTargetTimeAndQueuesCommittedRecord() =
        runTest {
            val row = nightly().apply { isEnabled = false }
            val repository =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7), Task(8)),
                    triggers = mutableListOf(row),
                )
            val scheduler = Scheduler()
            var targetAtQueue = -1L
            scheduler.onQueue = {
                targetAtQueue = repository.getTrigger(2L)?.triggerTarget ?: -1L
            }
            val viewModel = TriggerViewModel(repository, scheduler)
            viewModel.refresh()
            advanceUntilIdle()
            val triggers = viewModel.state.value.triggers
            val fromScreen = triggers.single()
            repository.updateTrigger(
                row.duplicate().apply {
                    triggerTarget = 8L
                    time = 555
                },
            )

            viewModel.setTriggerEnabled(fromScreen, true)
            advanceUntilIdle()

            val stored = repository.getTrigger(2L)!!
            assertTrue(stored.isEnabled)
            assertEquals(8L, stored.triggerTarget)
            assertEquals(555, stored.time)
            assertEquals(8L, targetAtQueue)
            assertEquals(1, scheduler.queueCalls)
            val stateTriggers = viewModel.state.value.triggers
            val rendered = stateTriggers.single()
            assertTrue(rendered.isEnabled)
            assertEquals(8L, rendered.triggerTarget)
            assertEquals(555, rendered.time)
        }

    @Test
    fun refreshUsesAtomicSnapshotInsteadOfSeparateTaskRead() =
        runTest {
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(nightly()),
                )
            val repository =
                object : DataRepository by data {
                    override suspend fun allTasks(): List<Task> = error("refresh must use the atomic snapshot")
                }
            val scheduler = Scheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()

            val current = data.getTrigger(2L)!!
            assertNotNull(data.getTask(current.triggerTarget))
            assertTrue(current.isEnabled)
            assertTrue(scheduler.cancelled.isEmpty())
            assertEquals(mapOf(7L to ""), viewModel.state.value.taskTitles)
            val stateTriggers = viewModel.state.value.triggers
            assertEquals(listOf(2L), stateTriggers.map { it.id })
        }

    @Test
    fun refreshSkipsReconciliationWhenTargetChangesAfterSnapshot() =
        runTest {
            val orphan =
                nightly().apply {
                    triggerTarget = 99L
                    isEnabled = true
                }
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(orphan),
                )
            val staleSnapshot = data.triggerListSnapshot()
            val repository =
                object : DataRepository by data {
                    override suspend fun triggerListSnapshot(): TriggerListSnapshot {
                        data.updateTrigger(orphan.duplicate().apply { triggerTarget = 7L })
                        return staleSnapshot
                    }
                }
            val scheduler = Scheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()

            val current = data.getTrigger(2L)!!
            assertTrue(current.isEnabled)
            assertEquals(7L, current.triggerTarget)
            assertTrue(scheduler.cancelled.isEmpty())
            val stateTriggers = viewModel.state.value.triggers
            assertEquals(7L, stateTriggers.single().triggerTarget)
        }

    @Test
    fun refreshSkipsReconciliationWhenScheduleChangesAfterSnapshot() =
        runTest {
            val orphan =
                nightly().apply {
                    triggerTarget = 99L
                    isEnabled = true
                }
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(orphan),
                )
            val staleSnapshot = data.triggerListSnapshot()
            val repository =
                object : DataRepository by data {
                    override suspend fun triggerListSnapshot(): TriggerListSnapshot {
                        data.triggers[0] =
                            orphan.duplicate().apply {
                                time = 600
                                isEnabled = true
                            }
                        return staleSnapshot
                    }
                }
            val scheduler = Scheduler()
            val viewModel = TriggerViewModel(repository, scheduler)

            viewModel.refresh()
            advanceUntilIdle()

            val current = data.getTrigger(2L)!!
            assertTrue(current.isEnabled)
            assertEquals(600, current.time)
            assertTrue(scheduler.cancelled.isEmpty())
            val stateTriggers = viewModel.state.value.triggers
            assertEquals(600, stateTriggers.single().time)
        }

    @Test
    fun editorTitleSaveOnDeletedTargetKeepsDraftReportsErrorAndRecoversDisabled() =
        runTest {
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(nightly()),
                )
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(data, 2L) { queued += it }
            advanceUntilIdle()
            TasksViewModel(data, Scheduler()).deleteTask(Task(7))
            advanceUntilIdle()
            assertNull(data.getTask(7L))
            assertFalse(data.getTrigger(2L)!!.isEnabled)

            viewModel.setTitle("Title only")
            viewModel.save()
            advanceUntilIdle()

            val failed = viewModel.state.value
            assertFalse(failed.saving)
            assertEquals("Title only", failed.title)
            assertEquals(R.string.trigger_save_target_missing, failed.errorMessageRes)
            assertEquals(
                R.string.trigger_save_target_missing,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )
            val stored = data.getTrigger(2L)!!
            assertFalse(stored.isEnabled)
            assertEquals("Nightly", stored.title)
            assertTrue(queued.isEmpty())

            viewModel.setEnabled(false)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(TriggerEditorViewModel.Effect.Finished, viewModel.effects.first())
            val recovered = data.getTrigger(2L)!!
            assertFalse(recovered.isEnabled)
            assertEquals("Title only", recovered.title)
            assertEquals(1, queued.size)
            assertFalse(queued.single().isEnabled)
        }

    @Test
    fun editorNewTriggerSaveRejectsDisappearedTargetWithoutCreatingRow() =
        runTest {
            val data = FakeDataRepository(tasks = mutableListOf(Task(7)))
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(data, 0L) { queued += it }
            advanceUntilIdle()
            data.tasks.clear()
            viewModel.setTitle("New trigger")

            viewModel.save()
            advanceUntilIdle()

            assertTrue(data.triggers.isEmpty())
            assertTrue(queued.isEmpty())
            assertFalse(viewModel.state.value.saving)
            assertEquals("New trigger", viewModel.state.value.title)
            assertEquals(R.string.trigger_save_target_missing, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.trigger_save_target_missing,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )
        }

    @Test
    fun editorNewTriggerDisabledSaveRejectsDisappearedTargetWithoutCreatingRow() =
        runTest {
            val data = FakeDataRepository(tasks = mutableListOf(Task(7)))
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(data, 0L) { queued += it }
            advanceUntilIdle()
            data.tasks.clear()
            viewModel.setTitle("New trigger")
            viewModel.setEnabled(false)

            viewModel.save()
            advanceUntilIdle()

            assertTrue(data.triggers.isEmpty())
            assertTrue(queued.isEmpty())
            assertFalse(viewModel.state.value.saving)
            assertFalse(viewModel.state.value.enabled)
            assertEquals("New trigger", viewModel.state.value.title)
            assertEquals(R.string.trigger_save_target_missing, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.trigger_save_target_missing,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )
        }

    @Test
    fun editorNewTriggerSaveRejectsWhenTargetDisappearsAtCreateAtomically() =
        runTest {
            val data = FakeDataRepository(tasks = mutableListOf(Task(7)))
            val repository =
                object : DataRepository by data {
                    override suspend fun createTriggerIfTargetExists(
                        trigger: Trigger,
                        withId: Boolean,
                    ): Trigger? {
                        data.tasks.clear()
                        return data.createTriggerIfTargetExists(trigger, withId)
                    }
                }
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(repository, 0L) { queued += it }
            advanceUntilIdle()
            viewModel.setTitle("New trigger")
            viewModel.setEnabled(false)

            viewModel.save()
            advanceUntilIdle()

            assertTrue(data.triggers.isEmpty())
            assertTrue(queued.isEmpty())
            assertFalse(viewModel.state.value.saving)
            assertFalse(viewModel.state.value.existingTrigger)
            assertFalse(viewModel.state.value.enabled)
            assertEquals("New trigger", viewModel.state.value.title)
            assertEquals(R.string.trigger_save_target_missing, viewModel.state.value.errorMessageRes)
            assertEquals(
                R.string.trigger_save_target_missing,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )
        }

    @Test
    fun editorSaveWarnsWhenTargetDisappearsBetweenValidationAndCommit() =
        runTest {
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(nightly()),
                )
            val repository =
                object : DataRepository by data {
                    override suspend fun updateTrigger(trigger: Trigger): Int {
                        data.tasks.clear()
                        return data.updateTrigger(trigger)
                    }
                }
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(repository, 2L) { queued += it }
            advanceUntilIdle()
            viewModel.setTitle("Title only")

            viewModel.save()
            advanceUntilIdle()

            val failed = viewModel.state.value
            assertFalse(failed.saving)
            assertTrue(failed.enabled)
            assertEquals("Title only", failed.title)
            assertEquals(R.string.trigger_save_target_missing, failed.errorMessageRes)
            assertEquals(
                R.string.trigger_save_target_missing,
                (viewModel.effects.first() as TriggerEditorViewModel.Effect.ValidationError).messageRes,
            )
            val stored = data.getTrigger(2L)!!
            assertFalse(stored.isEnabled)
            assertEquals("Title only", stored.title)
            assertEquals(1, queued.size)
            assertFalse(queued.single().isEnabled)
        }

    @Test
    fun editorSaveAfterTriggerDeletionKeepsDraftReportsErrorAndDoesNotQueue() =
        runTest {
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(nightly()),
                )
            val queued = mutableListOf<Trigger>()
            val viewModel = TriggerEditorViewModel(data, 2L) { queued += it }
            advanceUntilIdle()
            viewModel.setTitle("Changed")
            assertEquals(1, data.deleteTrigger(2L))

            viewModel.save()
            advanceUntilIdle()

            assertNull(data.getTrigger(2L))
            assertTrue(queued.isEmpty())
            assertFalse(viewModel.state.value.saving)
            assertEquals("Changed", viewModel.state.value.title)
            assertEquals(R.string.operation_failed, viewModel.state.value.errorMessageRes)
            val effect = viewModel.effects.first()
            assertNotEquals(TriggerEditorViewModel.Effect.Finished, effect)
            assertTrue(effect is TriggerEditorViewModel.Effect.ValidationError)
        }

    @Test
    fun refreshDuringTriggerCopyReconcilesByIdWithoutDuplicates() =
        runTest {
            val original = nightly()
            val data =
                FakeDataRepository(
                    tasks = mutableListOf(Task(7)),
                    triggers = mutableListOf(original),
                )
            val release = CompletableDeferred<Unit>()
            val repository =
                object : DataRepository by data {
                    override suspend fun createTrigger(
                        trigger: Trigger,
                        withId: Boolean,
                    ): Trigger {
                        val result = data.createTrigger(trigger, withId)
                        release.await()
                        return result
                    }
                }
            val viewModel = TriggerViewModel(repository, Scheduler())
            viewModel.refresh()
            advanceUntilIdle()
            viewModel.copyTrigger(original)
            advanceUntilIdle()
            viewModel.refresh()
            advanceUntilIdle()
            release.complete(Unit)
            advanceUntilIdle()

            val stateTriggers = viewModel.state.value.triggers
            val stateIds = stateTriggers.map { it.id }
            assertEquals(data.triggers.map { it.id }, stateIds)
            assertEquals(stateIds.size, stateIds.distinct().size)
        }
}
