package ca.pkay.rcloneexplorer.Database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RoomDatabaseMigrationTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    @Test
    fun upgradesVersionOneDatabaseWithoutLosingRows() = runBlocking(Dispatchers.IO) {
        val file = context.getDatabasePath(DatabaseInfo.DATABASE_NAME)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(DatabaseInfo.SQL_CREATE_TABLES_TASKS)
            db.version = 1
            val values = ContentValues().apply {
                put(Task.COLUMN_NAME_ID, 7L)
                put(Task.COLUMN_NAME_TITLE, "Legacy task")
                put(Task.COLUMN_NAME_REMOTE_ID, "drive")
                put(Task.COLUMN_NAME_REMOTE_TYPE, 1)
                put(Task.COLUMN_NAME_REMOTE_PATH, "remote")
                put(Task.COLUMN_NAME_LOCAL_PATH, "local")
                put(Task.COLUMN_NAME_SYNC_DIRECTION, 2)
            }
            db.insertOrThrow(Task.TABLE_NAME, null, values)
        }

        DatabaseHandler(context).use { db ->
            val task = db.getTask(7L)
            assertNotNull(task)
            assertEquals("Legacy task", task!!.title)
            assertEquals(2, task.direction)
            assertEquals("drive", task.remoteId)
            assertFalse(task.md5sum)
            assertFalse(task.wifionly)
            assertTrue(db.allTrigger.isEmpty())
            assertTrue(db.allFilters.isEmpty())
        }
    }

    @Test
    fun upgradesVersionSixDatabaseAndNormalizesDanglingFilterReferences() = runBlocking(Dispatchers.IO) {
        val file = context.getDatabasePath(DatabaseInfo.DATABASE_NAME)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(DatabaseInfo.SQL_CREATE_TABLES_TASKS)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_MD5)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_WIFI)
            db.execSQL(DatabaseInfo.SQL_CREATE_TABLE_TRIGGER)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TRIGGER_ADD_TYPE)
            db.execSQL(DatabaseInfo.SQL_CREATE_TABLE_FILTERS)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FILTER_ID)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_DELETE_EXCLUDED)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FOLLOWUPS_FAIL)
            db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FOLLOWUPS_SUCCESS)
            db.version = 6

            db.insertOrThrow(Filter.TABLE_NAME, null, ContentValues().apply {
                put(Filter.COLUMN_NAME_ID, 30L)
                put(Filter.COLUMN_NAME_TITLE, "Pictures")
                put(Filter.COLUMN_NAME_FILTERS, "+*.jpg")
            })
            db.insertOrThrow(Task.TABLE_NAME, null, ContentValues().apply {
                put(Task.COLUMN_NAME_ID, 10L)
                put(Task.COLUMN_NAME_TITLE, "Photos")
                put(Task.COLUMN_NAME_REMOTE_ID, "drive")
                put(Task.COLUMN_NAME_REMOTE_TYPE, 1)
                put(Task.COLUMN_NAME_REMOTE_PATH, "remote")
                put(Task.COLUMN_NAME_LOCAL_PATH, "local")
                put(Task.COLUMN_NAME_SYNC_DIRECTION, 1)
                put(Task.COLUMN_NAME_MD5SUM, 1)
                put(Task.COLUMN_NAME_WIFI_ONLY, 1)
                put(Task.COLUMN_NAME_FILTER_ID, 30L)
                put(Task.COLUMN_NAME_DELETE_EXCLUDED, 1)
                put(Task.COLUMN_NAME_ONFAIL_FOLLOWUP, 11L)
                put(Task.COLUMN_NAME_ONSUCCESS_FOLLOWUP, 12L)
            })
            db.insertOrThrow(Task.TABLE_NAME, null, ContentValues().apply {
                put(Task.COLUMN_NAME_ID, 11L)
                put(Task.COLUMN_NAME_TITLE, "Dangling filter")
                put(Task.COLUMN_NAME_FILTER_ID, 999L)
            })
            db.insertOrThrow(Trigger.TABLE_NAME, null, ContentValues().apply {
                put(Trigger.COLUMN_NAME_ID, 20L)
                put(Trigger.COLUMN_NAME_TITLE, "Nightly")
                put(Trigger.COLUMN_NAME_ENABLED, 0)
                put(Trigger.COLUMN_NAME_TIME, 90)
                put(Trigger.COLUMN_NAME_WEEKDAY, 0b00111111)
                put(Trigger.COLUMN_NAME_TARGET, 10L)
                put(Trigger.COLUMN_NAME_TYPE, Trigger.TRIGGER_TYPE_INTERVAL)
            })
        }

        DatabaseHandler(context).use { db ->
            val filter = db.getFilter(30L)
            assertNotNull(filter)
            assertEquals("Pictures", filter!!.title)
            val entries = filter.getFilters()
            assertEquals(1, entries.size)
            assertEquals(FilterEntry.FILTER_INCLUDE, entries[0].filterType)
            assertEquals("*.jpg", entries[0].filter)

            val task = db.getTask(10L)!!
            assertTrue(task.md5sum)
            assertTrue(task.wifionly)
            assertTrue(task.deleteExcluded)
            assertEquals(30L, task.filterId)
            assertEquals(11L, task.onFailFollowup)
            assertEquals(12L, task.onSuccessFollowup)
            assertNull(db.getTask(11L)!!.filterId)

            val trigger = db.getTrigger(20L)!!
            assertEquals("Nightly", trigger.title)
            assertFalse(trigger.isEnabled)
            assertEquals(90, trigger.time)
            assertEquals(0b00111111, trigger.getWeekdays())
            assertEquals(10L, trigger.triggerTarget)
            assertEquals(Trigger.TRIGGER_TYPE_INTERVAL, trigger.type)
        }
    }

    @Test
    fun facadeWritesAndBackupReplacementUseRoom() = runBlocking(Dispatchers.IO) {
        DatabaseHandler(context).use { db ->
            val filter = db.createFilter(Filter(id = 0).apply {
                title = "Videos"
                setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.mp4")))
            })
            assertTrue(filter.id > 0)
            val task = db.createTask(Task(0).apply {
                title = "Videos"
                remoteId = "drive"
                filterId = filter.id
            })
            assertTrue(task.id > 0)
            task.title = "Updated"
            db.updateTask(task)
            assertEquals("Updated", db.getTask(task.id)!!.title)

            val trigger = db.createTrigger(Trigger(-1).apply {
                title = "Daily"
                triggerTarget = task.id
            })
            assertTrue(trigger.id > 0)
            val copied = db.createTrigger(trigger.copy(id = trigger.id), withId = false)
            assertTrue(copied.id != trigger.id)
            assertTrue(copied.id > 0)

            db.replaceFromBackup(
                tasks = listOf(Task(100).apply { title = "Restored"; filterId = 500L }),
                triggers = listOf(Trigger(200).apply { title = "Restored trigger"; triggerTarget = 100L }),
                filters = listOf(Filter(300).apply { title = "Restored filter" })
            )
            assertTrue(db.getTask(task.id) == null)
            assertNull(db.getTask(100)!!.filterId)
            assertEquals(300L, db.getFilter(300)!!.id)
            assertEquals(200L, db.getTrigger(200)!!.id)
            assertTrue(db.deleteFilter(300L) > 0)
        }
    }
}
