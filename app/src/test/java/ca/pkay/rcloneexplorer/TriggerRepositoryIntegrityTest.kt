package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TriggerRepositoryIntegrityTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetDatabase() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
    }

    private fun task(
        db: DatabaseHandler,
        title: String,
    ): Task =
        db.createTask(
            Task(0).apply {
                this.title = title
            },
        )

    private fun trigger(
        target: Long,
        enabled: Boolean = false,
    ): Trigger =
        Trigger(0).apply {
            title = "Nightly"
            isEnabled = enabled
            time = 120
            triggerTarget = target
        }

    @Test
    fun updateTriggerReturnsAffectedRowsAndZeroWhenDeleted() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target = task(db, "Backup")
            val stored = db.createTrigger(trigger(target.id))

            stored.title = "Updated"
            assertEquals(1, db.updateTrigger(stored))
            assertEquals(1, db.deleteTrigger(stored.id))
            stored.title = "Stale"
            assertEquals(0, db.updateTrigger(stored))
        }

    @Test
    fun enabledOnlyUpdatePreservesNewerTargetAndTime() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target7 = task(db, "Seven")
            val target8 = task(db, "Eight")
            val stored = db.createTrigger(trigger(target7.id, enabled = false))
            val newer =
                stored.duplicate().apply {
                    triggerTarget = target8.id
                    time = 555
                }
            assertEquals(1, db.updateTrigger(newer))

            assertEquals(1, db.setTriggerEnabled(stored.id, true))

            val committed = db.getTrigger(stored.id)!!
            assertTrue(committed.isEnabled)
            assertEquals(target8.id, committed.triggerTarget)
            assertEquals(555, committed.time)
        }

    @Test
    fun enablingMissingTargetStaysDisabled() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target = task(db, "Backup")
            val stored = db.createTrigger(trigger(target.id, enabled = false))
            assertEquals(1, db.deleteTask(target.id))

            assertEquals(1, db.setTriggerEnabled(stored.id, true))

            assertFalse(db.getTrigger(stored.id)!!.isEnabled)
        }

    @Test
    fun updateTriggerForcesDisabledWhenTargetNoLongerExists() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target = task(db, "Backup")
            val stored = db.createTrigger(trigger(target.id, enabled = true))
            assertEquals(1, db.deleteTask(target.id))
            val stale =
                stored.duplicate().apply {
                    title = "Title only"
                    isEnabled = true
                }

            assertEquals(1, db.updateTrigger(stale))

            val committed = db.getTrigger(stored.id)!!
            assertFalse(committed.isEnabled)
            assertEquals("Title only", committed.title)
        }

    @Test
    fun conditionalEnabledUpdateSkipsChangedConfiguration() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target = task(db, "Backup")
            val stored = db.createTrigger(trigger(target.id, enabled = true))
            val expected = stored.duplicate()
            assertEquals(1, db.updateTrigger(stored.duplicate().apply { time = 555 }))

            assertEquals(0, db.setTriggerEnabledIfUnchanged(expected, false))
            assertTrue(db.getTrigger(stored.id)!!.isEnabled)

            val committed = db.getTrigger(stored.id)!!
            assertEquals(1, db.setTriggerEnabledIfUnchanged(committed, false))
            assertFalse(db.getTrigger(stored.id)!!.isEnabled)
        }

    @Test
    fun createTriggerIfTargetExistsRejectsMissingTargetWithoutInserting() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val validTarget = task(db, "Backup")

            assertNull(db.createTriggerIfTargetExists(trigger(999L, enabled = false)))
            assertNull(db.createTriggerIfTargetExists(trigger(999L, enabled = true)))
            assertTrue(db.allTrigger.isEmpty())

            val created = db.createTriggerIfTargetExists(trigger(validTarget.id, enabled = true))
            assertEquals(validTarget.id, created?.triggerTarget)
            assertTrue(created?.isEnabled == true)
            assertEquals(listOf(created?.id), db.allTrigger.map { it.id })
        }

    @Test
    fun deleteTaskAndDetachTriggersReturnsOnlyTriggersDetachedFromDeletedTask() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val removedTarget = task(db, "Removed")
            val remainingTarget = task(db, "Remaining")
            val detached = db.createTrigger(trigger(removedTarget.id, enabled = true))
            val retargeted = db.createTrigger(trigger(removedTarget.id, enabled = true))
            val other = db.createTrigger(trigger(remainingTarget.id, enabled = true))
            retargeted.triggerTarget = remainingTarget.id
            assertEquals(1, db.updateTrigger(retargeted))

            val detachedByDelete = db.deleteTaskAndDetachTriggers(removedTarget.id)

            assertEquals(listOf(detached.id), detachedByDelete.map { it.id })
            val storedDetached = db.getTrigger(detached.id)!!
            assertFalse(storedDetached.isEnabled)
            assertEquals(Trigger.TRIGGER_ID_DOESNTEXIST, storedDetached.triggerTarget)
            val storedRetargeted = db.getTrigger(retargeted.id)!!
            assertTrue(storedRetargeted.isEnabled)
            assertEquals(remainingTarget.id, storedRetargeted.triggerTarget)
            val storedOther = db.getTrigger(other.id)!!
            assertTrue(storedOther.isEnabled)
            assertEquals(remainingTarget.id, storedOther.triggerTarget)
        }

    @Test
    fun triggerListSnapshotReadsTasksAndTriggersTogether() =
        runBlocking(Dispatchers.IO) {
            val db = DatabaseHandler(context)
            val target = task(db, "Backup")
            val stored = db.createTrigger(trigger(target.id))

            val snapshot = db.triggerListSnapshot()

            assertEquals(listOf(target.id), snapshot.tasks.map { it.id })
            assertEquals(listOf("Backup"), snapshot.tasks.map { it.title })
            assertEquals(listOf(stored.id), snapshot.triggers.map { it.id })
        }
}
