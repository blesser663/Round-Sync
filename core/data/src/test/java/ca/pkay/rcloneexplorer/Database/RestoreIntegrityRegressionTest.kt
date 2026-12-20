@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class RestoreIntegrityRegressionTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        reset()
    }

    @After
    fun tearDown() {
        reset()
    }

    private fun reset() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    private fun task(
        db: DatabaseHandler,
        title: String,
        onSuccess: Long? = null,
        onFail: Long? = null,
    ): Task =
        db.createTask(
            Task(0).apply {
                this.title = title
                onSuccessFollowup = onSuccess
                onFailFollowup = onFail
            },
        )

    private fun trigger(
        db: DatabaseHandler,
        title: String,
        enabled: Boolean,
        target: Long,
    ): Trigger =
        db.createTrigger(
            Trigger(0).apply {
                this.title = title
                isEnabled = enabled
                triggerTarget = target
            },
        )

    @Test
    fun deletingTaskUnlinksIncomingFollowupsAndDetachesTargetingTriggers() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val target = task(db, "Target")
                val tail = task(db, "Tail")
                val successSource = task(db, "Success source", onSuccess = target.id)
                val failSource = task(db, "Fail source", onFail = target.id)
                val unrelated = task(db, "Unrelated", onSuccess = tail.id, onFail = -1L)
                target.onSuccessFollowup = tail.id
                db.updateTask(target)
                val enabledTargeting = trigger(db, "Enabled target", enabled = true, target = target.id)
                val disabledTargeting = trigger(db, "Disabled target", enabled = false, target = target.id)
                val validTrigger = trigger(db, "Valid target", enabled = true, target = tail.id)

                assertEquals(1, db.deleteTask(target.id))

                assertNull(db.getTask(target.id))
                assertNull(db.getTask(successSource.id)!!.onSuccessFollowup)
                assertNull(db.getTask(failSource.id)!!.onFailFollowup)
                assertEquals(tail.id, db.getTask(unrelated.id)!!.onSuccessFollowup)
                assertEquals(-1L, db.getTask(unrelated.id)!!.onFailFollowup)
                assertEquals("Tail", db.getTask(tail.id)!!.title)
                for (detachedId in listOf(enabledTargeting.id, disabledTargeting.id)) {
                    val detached = db.getTrigger(detachedId)!!
                    assertFalse(detached.isEnabled)
                    assertNotEquals(target.id, detached.triggerTarget)
                }
                val untouched = db.getTrigger(validTrigger.id)!!
                assertTrue(untouched.isEnabled)
                assertEquals(tail.id, untouched.triggerTarget)
            }
        }

    @Test
    fun legacyBackupRestoreDoesNotLetMissingReferencesBindToReusedIds() =
        runBlocking(Dispatchers.IO) {
            val legacy =
                """
                {
                  "tasks":[
                    {"id":10,"title":"Main","onSuccessFollowup":12,"onFailFollowup":13},
                    {"id":11,"title":"Followup","onSuccessFollowup":10,"onFailFollowup":-1}
                  ],
                  "trigger":[
                    {"id":20,"title":"Enabled dangling","enabled":true,"target":12},
                    {"id":21,"title":"Disabled dangling","enabled":false,"target":13},
                    {"id":22,"title":"Valid","enabled":true,"target":10}
                  ],
                  "filters":[]
                }
                """.trimIndent()

            Importer.importJson(legacy, context)

            DatabaseHandler(context).use { db ->
                assertLegacyReferencesPreserved(db)
                val firstNew = task(db, "Unrelated one")
                val secondNew = task(db, "Unrelated two")
                val usedIds = setOf(firstNew.id, secondNew.id)
                assertFalse("Missing follow-up id was reused: $usedIds", 12L in usedIds)
                assertFalse("Missing follow-up id was reused: $usedIds", 13L in usedIds)
                assertEquals(12L, db.getTask(10L)!!.onSuccessFollowup)
                assertEquals(13L, db.getTask(10L)!!.onFailFollowup)
                assertNotEquals(firstNew.id, db.getTask(10L)!!.onSuccessFollowup)
                assertNotEquals(secondNew.id, db.getTask(10L)!!.onFailFollowup)
                assertEquals(10L, db.getTask(11L)!!.onSuccessFollowup)
                assertTrue(db.getTrigger(22L)!!.isEnabled)
                assertEquals(10L, db.getTrigger(22L)!!.triggerTarget)
            }
        }

    @Test
    fun legacyBackupWithOnlyDanglingTriggerCannotBindToFirstCreatedTask() =
        runBlocking(Dispatchers.IO) {
            val legacy =
                """
                {
                  "tasks":[],
                  "trigger":[{"id":20,"title":"Dangling","enabled":true,"target":1}],
                  "filters":[]
                }
                """.trimIndent()
            Importer.importJson(legacy, context)
            DatabaseHandler(context).use { db ->
                assertFalse(db.getTrigger(20L)!!.isEnabled)
                assertEquals(1L, db.getTrigger(20L)!!.triggerTarget)
                val created = task(db, "First")
                assertNotEquals(1L, created.id)
                assertNotEquals(created.id, db.getTrigger(20L)!!.triggerTarget)
            }
        }

    private fun assertLegacyReferencesPreserved(db: DatabaseHandler) {
        assertEquals(12L, db.getTask(10L)!!.onSuccessFollowup)
        assertEquals(13L, db.getTask(10L)!!.onFailFollowup)
        assertEquals(10L, db.getTask(11L)!!.onSuccessFollowup)
        assertEquals(-1L, db.getTask(11L)!!.onFailFollowup)
        assertFalse(db.getTrigger(20L)!!.isEnabled)
        assertEquals(12L, db.getTrigger(20L)!!.triggerTarget)
        assertFalse(db.getTrigger(21L)!!.isEnabled)
        assertEquals(13L, db.getTrigger(21L)!!.triggerTarget)
        assertTrue(db.getTrigger(22L)!!.isEnabled)
        assertEquals(10L, db.getTrigger(22L)!!.triggerTarget)
    }

    @Test
    fun exportDeleteRestoreFreshDoesNotBindOldReferencesToNewTask() =
        runBlocking(Dispatchers.IO) {
            verifyExportDeleteRestore(fresh = true)
        }

    @Test
    fun exportDeleteRestoreSameDatabaseDoesNotBindOldReferencesToNewTask() =
        runBlocking(Dispatchers.IO) {
            verifyExportDeleteRestore(fresh = false)
        }

    private fun verifyExportDeleteRestore(fresh: Boolean) {
        val source = DatabaseHandler(context)
        val survivor = task(source, "Survivor")
        val removed = task(source, "Removed")
        survivor.onSuccessFollowup = removed.id
        survivor.onFailFollowup = removed.id
        source.updateTask(survivor)
        val enabledTrigger = trigger(source, "Enabled", enabled = true, target = removed.id)
        val disabledTrigger = trigger(source, "Disabled", enabled = false, target = removed.id)
        val validTrigger = trigger(source, "Valid", enabled = true, target = survivor.id)

        assertEquals(1, source.deleteTask(removed.id))
        assertNull(source.getTask(survivor.id)!!.onSuccessFollowup)
        assertNull(source.getTask(survivor.id)!!.onFailFollowup)
        for (detachedId in listOf(enabledTrigger.id, disabledTrigger.id)) {
            assertFalse(source.getTrigger(detachedId)!!.isEnabled)
            assertNotEquals(removed.id, source.getTrigger(detachedId)!!.triggerTarget)
        }

        val backup = Exporter.create(context)
        if (fresh) {
            AppDatabase.clearInstanceForTest()
            context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        }
        Importer.importJson(backup, context)

        DatabaseHandler(context).use { restored ->
            val detachedIds = listOf(enabledTrigger.id, disabledTrigger.id)
            assertRestoredReferencesDetached(restored, survivor.id, removed.id, detachedIds, validTrigger.id)
            val created = task(restored, "Unrelated")
            assertNotEquals(created.id, restored.getTask(survivor.id)!!.onSuccessFollowup)
            assertNotEquals(created.id, restored.getTask(survivor.id)!!.onFailFollowup)
            for (detachedId in detachedIds) {
                assertNotEquals(created.id, restored.getTrigger(detachedId)!!.triggerTarget)
            }
        }
    }

    private fun assertRestoredReferencesDetached(
        db: DatabaseHandler,
        survivorId: Long,
        removedId: Long,
        detachedTriggerIds: List<Long>,
        validTriggerId: Long,
    ) {
        assertNull(db.getTask(removedId))
        assertNull(db.getTask(survivorId)!!.onSuccessFollowup)
        assertNull(db.getTask(survivorId)!!.onFailFollowup)
        for (detachedId in detachedTriggerIds) {
            assertFalse(db.getTrigger(detachedId)!!.isEnabled)
        }
        assertTrue(db.getTrigger(validTriggerId)!!.isEnabled)
        assertEquals(survivorId, db.getTrigger(validTriggerId)!!.triggerTarget)
    }
}
