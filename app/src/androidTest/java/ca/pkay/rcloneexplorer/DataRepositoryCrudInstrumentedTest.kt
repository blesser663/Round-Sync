package ca.pkay.rcloneexplorer

import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataRepositoryCrudInstrumentedTest {
    @Test(timeout = 30000)
    fun filterRoundTripWithCleanup() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val repository = LocalDataRepository(context)
            val suffix = System.nanoTime().toString()
            val filterIds = mutableListOf<Long>()
            try {
                val rawFilters = "+**/*.txt${System.lineSeparator()}-**/.thumbnails/**${System.lineSeparator()}"
                val filter =
                    Filter(0).apply {
                        title = "it-filter-$suffix"
                        setFiltersRaw(rawFilters)
                    }
                val createdFilter = repository.createFilter(filter)
                filterIds.add(createdFilter.id)
                assertTrue(createdFilter.id > 0)
                val loadedFilter = repository.getFilter(createdFilter.id)
                assertNotNull(loadedFilter)
                assertEquals(filter.title, loadedFilter!!.title)
                assertEquals(rawFilters, loadedFilter.getFiltersRaw())
                val entries = loadedFilter.getFilters()
                assertEquals(2, entries.size)
                assertEquals(FilterEntry.FILTER_INCLUDE, entries[0].filterType)
                assertEquals("**/*.txt", entries[0].filter)
                assertEquals(FilterEntry.FILTER_EXCLUDE, entries[1].filterType)
                assertEquals("**/.thumbnails/**", entries[1].filter)
                assertEquals(1, repository.deleteFilter(createdFilter.id))
                assertNull(repository.getFilter(createdFilter.id))
                assertEquals(0, repository.deleteFilter(createdFilter.id))
            } finally {
                for (id in filterIds) {
                    runCatching { repository.deleteFilter(id) }
                }
            }
        }

    @Test(timeout = 30000)
    fun taskTriggerRoundTripWithCleanup() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val repository = LocalDataRepository(context)
            val suffix = System.nanoTime().toString()
            val filter = repository.createFilter(Filter(0).apply { title = "it-task-filter-$suffix" })
            val taskIds = mutableListOf<Long>()
            val triggerIds = mutableListOf<Long>()
            try {
                val task =
                    Task(0).apply {
                        title = "it-task-$suffix"
                        remoteId = "it-remote-$suffix"
                        remoteType = 99
                        remotePath = "//$remoteId/out"
                        localPath = "/storage/emulated/0/Download/it-$suffix"
                        direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                        md5sum = true
                        wifionly = true
                        filterId = filter.id
                        deleteExcluded = true
                        onFailFollowup = 12345L
                        onSuccessFollowup = 67890L
                    }
                val createdTask = repository.createTask(task)
                taskIds.add(createdTask.id)
                assertTrue(createdTask.id > 0)
                val loadedTask = repository.getTask(createdTask.id)
                assertNotNull(loadedTask)
                loadedTask!!
                assertEquals(task.title, loadedTask.title)
                assertEquals(task.remoteId, loadedTask.remoteId)
                assertEquals(task.remoteType, loadedTask.remoteType)
                assertEquals(task.remotePath, loadedTask.remotePath)
                assertEquals(task.localPath, loadedTask.localPath)
                assertEquals(task.direction, loadedTask.direction)
                assertTrue(loadedTask.md5sum)
                assertTrue(loadedTask.wifionly)
                assertEquals(filter.id, loadedTask.filterId)
                assertTrue(loadedTask.deleteExcluded)
                assertEquals(12345L, loadedTask.onFailFollowup)
                assertEquals(67890L, loadedTask.onSuccessFollowup)

                val duplicatedTask =
                    loadedTask.duplicate(newId = 0).apply {
                        title = "it-task-copy-$suffix"
                    }
                val createdTaskCopy = repository.createTask(duplicatedTask)
                taskIds.add(createdTaskCopy.id)
                assertNotEquals(createdTask.id, createdTaskCopy.id)
                val loadedTaskCopy = repository.getTask(createdTaskCopy.id)!!
                assertEquals("it-task-copy-$suffix", loadedTaskCopy.title)
                assertEquals(loadedTask.remoteId, loadedTaskCopy.remoteId)
                assertEquals(loadedTask.remoteType, loadedTaskCopy.remoteType)
                assertEquals(loadedTask.remotePath, loadedTaskCopy.remotePath)
                assertEquals(loadedTask.localPath, loadedTaskCopy.localPath)
                assertEquals(loadedTask.direction, loadedTaskCopy.direction)
                assertEquals(loadedTask.md5sum, loadedTaskCopy.md5sum)
                assertEquals(loadedTask.wifionly, loadedTaskCopy.wifionly)
                assertEquals(loadedTask.filterId, loadedTaskCopy.filterId)
                assertEquals(loadedTask.deleteExcluded, loadedTaskCopy.deleteExcluded)
                assertEquals(loadedTask.onFailFollowup, loadedTaskCopy.onFailFollowup)
                assertEquals(loadedTask.onSuccessFollowup, loadedTaskCopy.onSuccessFollowup)

                loadedTask.title = "it-task-updated-$suffix"
                loadedTask.direction = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
                loadedTask.md5sum = false
                loadedTask.wifionly = false
                loadedTask.deleteExcluded = false
                loadedTask.filterId = null
                loadedTask.onFailFollowup = null
                loadedTask.onSuccessFollowup = null
                repository.updateTask(loadedTask)
                val updatedTask = LocalDataRepository(context).getTask(createdTask.id)!!
                assertEquals("it-task-updated-$suffix", updatedTask.title)
                assertEquals(SyncDirectionObject.SYNC_REMOTE_TO_LOCAL, updatedTask.direction)
                assertFalse(updatedTask.md5sum)
                assertFalse(updatedTask.wifionly)
                assertFalse(updatedTask.deleteExcluded)
                assertNull(updatedTask.filterId)
                assertNull(updatedTask.onFailFollowup)
                assertNull(updatedTask.onSuccessFollowup)

                val trigger =
                    Trigger(0).apply {
                        title = "it-trigger-$suffix"
                        isEnabled = false
                        time = 1234
                        type = Trigger.TRIGGER_TYPE_INTERVAL
                        triggerTarget = createdTask.id
                        setWeekdays(0b0010101.toByte())
                    }
                val createdTrigger = repository.createTrigger(trigger)
                triggerIds.add(createdTrigger.id)
                assertTrue(createdTrigger.id > 0)
                val loadedTrigger = repository.getTrigger(createdTrigger.id)
                assertNotNull(loadedTrigger)
                loadedTrigger!!
                assertEquals(trigger.title, loadedTrigger.title)
                assertFalse(loadedTrigger.isEnabled)
                assertEquals(1234, loadedTrigger.time)
                assertEquals(Trigger.TRIGGER_TYPE_INTERVAL, loadedTrigger.type)
                assertEquals(createdTask.id, loadedTrigger.triggerTarget)
                assertEquals(0b0010101, loadedTrigger.getWeekdays())
                assertTrue(loadedTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_MON))
                assertFalse(loadedTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_TUE))
                assertTrue(loadedTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_WED))

                val duplicatedTrigger =
                    loadedTrigger.duplicate(newId = 0).apply {
                        title = "it-trigger-copy-$suffix"
                        isEnabled = true
                    }
                val createdTriggerCopy = repository.createTrigger(duplicatedTrigger)
                triggerIds.add(createdTriggerCopy.id)
                val loadedTriggerCopy = repository.getTrigger(createdTriggerCopy.id)!!
                assertEquals("it-trigger-copy-$suffix", loadedTriggerCopy.title)
                assertTrue(loadedTriggerCopy.isEnabled)
                assertEquals(loadedTrigger.time, loadedTriggerCopy.time)
                assertEquals(loadedTrigger.type, loadedTriggerCopy.type)
                assertEquals(loadedTrigger.triggerTarget, loadedTriggerCopy.triggerTarget)
                assertEquals(loadedTrigger.getWeekdays(), loadedTriggerCopy.getWeekdays())

                loadedTrigger.title = "it-trigger-updated-$suffix"
                loadedTrigger.isEnabled = true
                loadedTrigger.time = 900
                loadedTrigger.type = Trigger.TRIGGER_TYPE_SCHEDULE
                loadedTrigger.setWeekdays(0b1000001.toByte())
                repository.updateTrigger(loadedTrigger)
                val updatedTrigger = LocalDataRepository(context).getTrigger(createdTrigger.id)!!
                assertEquals("it-trigger-updated-$suffix", updatedTrigger.title)
                assertTrue(updatedTrigger.isEnabled)
                assertEquals(900, updatedTrigger.time)
                assertEquals(Trigger.TRIGGER_TYPE_SCHEDULE, updatedTrigger.type)
                assertEquals(0b1000001, updatedTrigger.getWeekdays())
                assertFalse(updatedTrigger.isEnabledAtDay(Trigger.TRIGGER_DAY_TUE))

                val snapshot = repository.taskAndTriggerSnapshot()
                assertTrue(snapshot.first)
                assertTrue(snapshot.second.any { it.id == createdTrigger.id })

                assertEquals(1, repository.deleteTask(createdTaskCopy.id))
                assertNull(repository.getTask(createdTaskCopy.id))
                assertEquals(0, repository.deleteTask(createdTaskCopy.id))
                assertEquals(1, repository.deleteTrigger(createdTriggerCopy.id))
                assertNull(repository.getTrigger(createdTriggerCopy.id))
                assertEquals(0, repository.deleteTrigger(createdTriggerCopy.id))
            } finally {
                for (id in taskIds) {
                    runCatching { repository.deleteTask(id) }
                }
                for (id in triggerIds) {
                    runCatching { repository.deleteTrigger(id) }
                }
                runCatching { repository.deleteFilter(filter.id) }
            }
        }
}
