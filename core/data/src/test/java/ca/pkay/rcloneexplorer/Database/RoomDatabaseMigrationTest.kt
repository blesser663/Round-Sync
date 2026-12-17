package ca.pkay.rcloneexplorer.Database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONException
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@Suppress("LargeClass", "LongMethod")
class RoomDatabaseMigrationTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        ConfigurationGeneration.resetForTest(context)
    }

    private fun createLegacyDatabase(version: Int) {
        val file = context.getDatabasePath(DatabaseInfo.DATABASE_NAME)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            if (version >= 7) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `filter_table` " +
                        "(`filter_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`filter_title` TEXT, `filter_filters` TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trigger_table` " +
                        "(`trigger_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`trigger_title` TEXT, `trigger_enabled` INTEGER, `trigger_time` INTEGER, " +
                        "`trigger_weekday` INTEGER, `trigger_target` INTEGER, " +
                        "`trigger_type` INTEGER DEFAULT 0)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `task_table` " +
                        "(`task_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `task_title` TEXT, " +
                        "`task_remote_id` TEXT, `task_remote_type` INTEGER, `task_remote_path` TEXT, " +
                        "`task_local_path` TEXT, `task_direction` INTEGER, `task_use_md5sum` INTEGER, " +
                        "`task_use_only_wifi` INTEGER, `task_filter_id` INTEGER, " +
                        "`task_delete_excluded` INTEGER, `task_onFailFollowupTask` INTEGER, " +
                        "`task_onSuccessFollowupTask` INTEGER, " +
                        "FOREIGN KEY(`task_filter_id`) REFERENCES `filter_table`(`filter_id`) " +
                        "ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_task_table_task_filter_id` " +
                        "ON `task_table` (`task_filter_id`)",
                )
            } else {
                db.execSQL(DatabaseInfo.SQL_CREATE_TABLES_TASKS)
                if (version >= 2) db.execSQL(DatabaseInfo.SQL_CREATE_TABLE_TRIGGER)
                if (version >= 3) {
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_MD5)
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_WIFI)
                }
                if (version >= 4) db.execSQL(DatabaseInfo.SQL_UPDATE_TRIGGER_ADD_TYPE)
                if (version >= 5) {
                    db.execSQL(DatabaseInfo.SQL_CREATE_TABLE_FILTERS)
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FILTER_ID)
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_DELETE_EXCLUDED)
                }
            }
            if (version >= 5) {
                db.insertOrThrow(
                    Filter.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Filter.COLUMN_NAME_ID, 30L)
                        put(Filter.COLUMN_NAME_TITLE, "Legacy filter")
                        put(Filter.COLUMN_NAME_FILTERS, "+*.jpg")
                    },
                )
            }
            if (version >= 6) {
                if (version < 7) {
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FOLLOWUPS_FAIL)
                    db.execSQL(DatabaseInfo.SQL_UPDATE_TASK_ADD_FOLLOWUPS_SUCCESS)
                }
                for ((id, title) in listOf(11L to "On fail", 12L to "On success")) {
                    db.insertOrThrow(
                        Task.TABLE_NAME,
                        null,
                        ContentValues().apply {
                            put(Task.COLUMN_NAME_ID, id)
                            put(Task.COLUMN_NAME_TITLE, title)
                            put(Task.COLUMN_NAME_SYNC_DIRECTION, 1)
                        },
                    )
                }
            }
            db.version = version
            db.insertOrThrow(
                Task.TABLE_NAME,
                null,
                ContentValues().apply {
                    put(Task.COLUMN_NAME_ID, 10L)
                    put(Task.COLUMN_NAME_TITLE, "Legacy task")
                    put(Task.COLUMN_NAME_REMOTE_ID, "drive")
                    put(Task.COLUMN_NAME_REMOTE_TYPE, 1)
                    put(Task.COLUMN_NAME_REMOTE_PATH, "remote")
                    put(Task.COLUMN_NAME_LOCAL_PATH, "local")
                    put(Task.COLUMN_NAME_SYNC_DIRECTION, 2)
                    if (version >= 3) {
                        put(Task.COLUMN_NAME_MD5SUM, 1)
                        put(Task.COLUMN_NAME_WIFI_ONLY, 1)
                    }
                    if (version >= 5) {
                        put(Task.COLUMN_NAME_FILTER_ID, 30L)
                        put(Task.COLUMN_NAME_DELETE_EXCLUDED, 1)
                    }
                    if (version >= 6) {
                        put(Task.COLUMN_NAME_ONFAIL_FOLLOWUP, 11L)
                        put(Task.COLUMN_NAME_ONSUCCESS_FOLLOWUP, 12L)
                    }
                },
            )
            if (version >= 2) {
                db.insertOrThrow(
                    Trigger.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Trigger.COLUMN_NAME_ID, 20L)
                        put(Trigger.COLUMN_NAME_TITLE, "Legacy trigger")
                        put(Trigger.COLUMN_NAME_ENABLED, 1)
                        put(Trigger.COLUMN_NAME_TIME, 90)
                        put(Trigger.COLUMN_NAME_WEEKDAY, 0b00111111)
                        put(Trigger.COLUMN_NAME_TARGET, 10L)
                        if (version >= 4) put(Trigger.COLUMN_NAME_TYPE, Trigger.TRIGGER_TYPE_INTERVAL)
                    },
                )
            }
        }
    }

    @Test
    fun upgradesEverySupportedLegacyVersion() =
        runBlocking(Dispatchers.IO) {
            for (version in 1..7) {
                AppDatabase.clearInstanceForTest()
                context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
                createLegacyDatabase(version)
                try {
                    DatabaseHandler(context).use { db ->
                        val task = db.getTask(10L)!!
                        assertEquals("Legacy task", task.title)
                        assertEquals("drive", task.remoteId)
                        assertEquals(2, task.direction)
                        assertEquals(version >= 3, task.md5sum)
                        assertEquals(version >= 3, task.wifionly)
                        assertEquals(version >= 5, task.deleteExcluded)
                        assertEquals(if (version >= 5) 30L else null, task.filterId)
                        assertEquals(if (version >= 6) 11L else null, task.onFailFollowup)
                        assertEquals(if (version >= 6) 12L else null, task.onSuccessFollowup)
                        assertNull("migration must not invent a root mode for v$version", task.remoteRootMode)

                        if (version >= 2) {
                            val trigger = db.getTrigger(20L)!!
                            assertEquals("Legacy trigger", trigger.title)
                            assertEquals(90, trigger.time)
                            assertEquals(0b00111111, trigger.getWeekdays())
                            assertEquals(
                                if (version >= 4) {
                                    Trigger.TRIGGER_TYPE_INTERVAL
                                } else {
                                    Trigger.TRIGGER_TYPE_SCHEDULE
                                },
                                trigger.type,
                            )
                        } else {
                            assertTrue(db.allTrigger.isEmpty())
                        }
                        if (version >= 5) {
                            val filter = db.getFilter(30L)!!
                            assertEquals("Legacy filter", filter.title)
                            assertEquals("+*.jpg", filter.getFiltersRaw())
                        } else {
                            assertTrue(db.allFilters.isEmpty())
                        }
                    }
                } finally {
                    AppDatabase.clearInstanceForTest()
                    context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
                }
            }
        }

    @Test
    fun corruptedOrPartialImportPreservesExistingData() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter =
                    db.createFilter(
                        Filter(0).apply {
                            title = "Original filter"
                            setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")))
                        },
                    )
                val task =
                    db.createTask(
                        Task(0).apply {
                            title = "Original task"
                            remoteId = "drive"
                            filterId = filter.id
                        },
                    )
                val trigger =
                    db.createTrigger(
                        Trigger(-1).apply {
                            title = "Original trigger"
                            triggerTarget = task.id
                        },
                    )
                val invalidBackups =
                    listOf(
                        "not-json",
                        """{"tasks":[],"trigger":[]}""",
                        """{"tasks":[],"trigger":[],"filters":[{"id":"bad"}]}""",
                        """{"tasks":[{"id":1}],"trigger":[],"filters":[{"title":"missing id"}]}""",
                    )
                for (backup in invalidBackups) {
                    val failure = runCatching { Importer.importJson(backup, context) }.exceptionOrNull()
                    assertTrue("Expected JSONException for $backup but got $failure", failure is JSONException)
                    assertEquals("Original task", db.getTask(task.id)!!.title)
                    assertEquals("Original trigger", db.getTrigger(trigger.id)!!.title)
                    assertEquals("Original filter", db.getFilter(filter.id)!!.title)
                }
            }
        }

    @Test
    fun failedReplacementRollsBackAndCanRecover() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter = db.createFilter(Filter(0).apply { title = "Original filter" })
                val task =
                    db.createTask(
                        Task(0).apply {
                            title = "Original task"
                            filterId = filter.id
                        },
                    )
                val trigger =
                    db.createTrigger(
                        Trigger(-1).apply {
                            title = "Original trigger"
                            triggerTarget = task.id
                        },
                    )
                val failure =
                    runCatching {
                        db.replaceFromBackup(
                            tasks =
                                listOf(
                                    Task(100).apply {
                                        title = "Imported task"
                                        filterId = 300L
                                    },
                                ),
                            triggers =
                                listOf(
                                    Trigger(200).apply {
                                        title = "Imported trigger"
                                        triggerTarget = 100L
                                    },
                                    Trigger(200).apply {
                                        title = "Duplicate trigger"
                                        triggerTarget = 100L
                                    },
                                ),
                            filters = listOf(Filter(300).apply { title = "Imported filter" }),
                        )
                    }.exceptionOrNull()
                assertNotNull(failure)
                assertEquals("Original task", db.getTask(task.id)!!.title)
                assertEquals("Original trigger", db.getTrigger(trigger.id)!!.title)
                assertEquals("Original filter", db.getFilter(filter.id)!!.title)
                assertNull(db.getTask(100L))

                db.replaceFromBackup(
                    tasks =
                        listOf(
                            Task(100).apply {
                                title = "Recovered task"
                                filterId = 300L
                            },
                        ),
                    triggers =
                        listOf(
                            Trigger(200).apply {
                                title = "Recovered trigger"
                                triggerTarget = 100L
                            },
                        ),
                    filters = listOf(Filter(300).apply { title = "Recovered filter" }),
                )
                assertNull(db.getTask(task.id))
                assertNull(db.getTrigger(trigger.id))
                assertNull(db.getFilter(filter.id))
                assertEquals("Recovered task", db.getTask(100L)!!.title)
                assertEquals(300L, db.getTask(100L)!!.filterId)
                assertEquals("Recovered trigger", db.getTrigger(200L)!!.title)
                assertEquals("Recovered filter", db.getFilter(300L)!!.title)
            }
        }

    @Test
    fun concurrentRepositoryWritesRetainAllRows() =
        runBlocking(Dispatchers.IO) {
            val repository = LocalDataRepository(context)
            val filters =
                (1..20)
                    .map { index ->
                        async(Dispatchers.IO) {
                            repository.createFilter(Filter(0).apply { title = "Filter $index" })
                        }
                    }.awaitAll()
            val tasks =
                (1..20)
                    .map { index ->
                        async(Dispatchers.IO) {
                            repository.createTask(
                                Task(0).apply {
                                    title = "Task $index"
                                    remoteId = "drive"
                                    filterId = filters.first().id
                                },
                            )
                        }
                    }.awaitAll()
            val triggers =
                (1..20)
                    .map { index ->
                        async(Dispatchers.IO) {
                            repository.createTrigger(
                                Trigger(-1).apply {
                                    title = "Trigger $index"
                                    triggerTarget = tasks.first().id
                                },
                            )
                        }
                    }.awaitAll()

            assertEquals(20, filters.map { it.id }.distinct().size)
            assertEquals(20, tasks.map { it.id }.distinct().size)
            assertEquals(20, triggers.map { it.id }.distinct().size)
            assertEquals(20, repository.allFilters().size)
            assertEquals(20, repository.allTasks().size)
            assertEquals(20, repository.allTriggers().size)
        }

    @Test
    fun upgradesVersionOneDatabaseWithoutLosingRows() =
        runBlocking(Dispatchers.IO) {
            val file = context.getDatabasePath(DatabaseInfo.DATABASE_NAME)
            file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                db.execSQL(DatabaseInfo.SQL_CREATE_TABLES_TASKS)
                db.version = 1
                val values =
                    ContentValues().apply {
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
    fun upgradesVersionSixDatabaseAndNormalizesDanglingFilterReferences() =
        runBlocking(Dispatchers.IO) {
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

                db.insertOrThrow(
                    Filter.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Filter.COLUMN_NAME_ID, 30L)
                        put(Filter.COLUMN_NAME_TITLE, "Pictures")
                        put(Filter.COLUMN_NAME_FILTERS, "+*.jpg")
                    },
                )
                db.insertOrThrow(
                    Task.TABLE_NAME,
                    null,
                    ContentValues().apply {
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
                    },
                )
                db.insertOrThrow(
                    Task.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Task.COLUMN_NAME_ID, 11L)
                        put(Task.COLUMN_NAME_TITLE, "Dangling filter")
                        put(Task.COLUMN_NAME_FILTER_ID, 999L)
                    },
                )
                db.insertOrThrow(
                    Task.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Task.COLUMN_NAME_ID, 12L)
                        put(Task.COLUMN_NAME_TITLE, "Followup")
                    },
                )
                db.insertOrThrow(
                    Trigger.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Trigger.COLUMN_NAME_ID, 20L)
                        put(Trigger.COLUMN_NAME_TITLE, "Nightly")
                        put(Trigger.COLUMN_NAME_ENABLED, 0)
                        put(Trigger.COLUMN_NAME_TIME, 90)
                        put(Trigger.COLUMN_NAME_WEEKDAY, 0b00111111)
                        put(Trigger.COLUMN_NAME_TARGET, 10L)
                        put(Trigger.COLUMN_NAME_TYPE, Trigger.TRIGGER_TYPE_INTERVAL)
                    },
                )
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
    fun facadeWritesAndBackupReplacementUseRoom() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter =
                    db.createFilter(
                        Filter(id = 0).apply {
                            title = "Videos"
                            setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.mp4")))
                        },
                    )
                assertTrue(filter.id > 0)
                val task =
                    db.createTask(
                        Task(0).apply {
                            title = "Videos"
                            remoteId = "drive"
                            filterId = filter.id
                        },
                    )
                assertTrue(task.id > 0)
                task.title = "Updated"
                db.updateTask(task)
                assertEquals("Updated", db.getTask(task.id)!!.title)

                val trigger =
                    db.createTrigger(
                        Trigger(-1).apply {
                            title = "Daily"
                            triggerTarget = task.id
                        },
                    )
                assertTrue(trigger.id > 0)
                val copied = db.createTrigger(trigger.copy(id = trigger.id), withId = false)
                assertTrue(copied.id != trigger.id)
                assertTrue(copied.id > 0)

                db.replaceFromBackup(
                    tasks =
                        listOf(
                            Task(100).apply {
                                title = "Restored"
                                filterId = 300L
                            },
                        ),
                    triggers =
                        listOf(
                            Trigger(200).apply {
                                title = "Restored trigger"
                                triggerTarget = 100L
                            },
                        ),
                    filters = listOf(Filter(300).apply { title = "Restored filter" }),
                )
                assertTrue(db.getTask(task.id) == null)
                assertEquals(300L, db.getTask(100)!!.filterId)
                assertEquals(300L, db.getFilter(300)!!.id)
                assertEquals(200L, db.getTrigger(200)!!.id)
                assertEquals(0, db.deleteFilter(300L))
                assertTrue(db.deleteTask(100L) > 0)
                assertTrue(db.deleteFilter(300L) > 0)
            }
        }

    @Test
    fun migrationPreservesFollowupAndTriggerReferences() =
        runBlocking(Dispatchers.IO) {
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

                db.insertOrThrow(
                    Task.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Task.COLUMN_NAME_ID, 10L)
                        put(Task.COLUMN_NAME_TITLE, "Main task")
                        put(Task.COLUMN_NAME_ONFAIL_FOLLOWUP, 11L)
                        put(Task.COLUMN_NAME_ONSUCCESS_FOLLOWUP, 999L)
                    },
                )
                db.insertOrThrow(
                    Task.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Task.COLUMN_NAME_ID, 11L)
                        put(Task.COLUMN_NAME_TITLE, "Valid followup")
                        put(Task.COLUMN_NAME_ONFAIL_FOLLOWUP, -1L)
                        put(Task.COLUMN_NAME_ONSUCCESS_FOLLOWUP, 888L)
                    },
                )
                db.insertOrThrow(
                    Trigger.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Trigger.COLUMN_NAME_ID, 20L)
                        put(Trigger.COLUMN_NAME_TITLE, "Valid trigger")
                        put(Trigger.COLUMN_NAME_TARGET, 10L)
                    },
                )
                db.insertOrThrow(
                    Trigger.TABLE_NAME,
                    null,
                    ContentValues().apply {
                        put(Trigger.COLUMN_NAME_ID, 21L)
                        put(Trigger.COLUMN_NAME_TITLE, "Dangling trigger")
                        put(Trigger.COLUMN_NAME_TARGET, 999L)
                    },
                )
            }

            DatabaseHandler(context).use { db ->
                val mainTask = db.getTask(10L)!!
                assertEquals(11L, mainTask.onFailFollowup)
                assertEquals(999L, mainTask.onSuccessFollowup)
                val followup = db.getTask(11L)!!
                assertEquals(-1L, followup.onFailFollowup)
                assertEquals(888L, followup.onSuccessFollowup)
                assertEquals(10L, db.getTrigger(20L)!!.triggerTarget)
                assertEquals(999L, db.getTrigger(21L)!!.triggerTarget)
            }
        }

    @Test
    fun backupReplacementPreservesFollowupAndTriggerReferences() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                db.replaceFromBackup(
                    tasks =
                        listOf(
                            Task(100).apply {
                                title = "Main"
                                filterId = 300L
                                onFailFollowup = 101L
                                onSuccessFollowup = 999L
                            },
                            Task(101).apply {
                                title = "Followup"
                                filterId = null
                                onFailFollowup = -1L
                                onSuccessFollowup = -1L
                            },
                        ),
                    triggers =
                        listOf(
                            Trigger(200).apply {
                                title = "Valid"
                                triggerTarget = 100L
                            },
                            Trigger(201).apply {
                                title = "Dangling"
                                triggerTarget = 999L
                            },
                        ),
                    filters = listOf(Filter(300).apply { title = "Filter" }),
                )

                val main = db.getTask(100L)!!
                assertEquals(300L, main.filterId)
                assertEquals(101L, main.onFailFollowup)
                assertEquals(999L, main.onSuccessFollowup)
                val followup = db.getTask(101L)!!
                assertNull(followup.filterId)
                assertEquals(-1L, followup.onFailFollowup)
                assertEquals(-1L, followup.onSuccessFollowup)
                assertEquals(100L, db.getTrigger(200L)!!.triggerTarget)
                assertEquals(999L, db.getTrigger(201L)!!.triggerTarget)
            }
        }

    @Test
    fun oldBackupImportPreservesReferencesAndKeepsCompatibility() =
        runBlocking(Dispatchers.IO) {
            val legacy =
                """
                {
                  "tasks":[
                    {"id":10,"name":"Photos","syncDirection":2,"filterId":30,"onFailFollowup":999},
                    {"id":11,"name":"Followup","onSuccessFollowup":10}
                  ],
                  "trigger":[{"id":20,"enabled":false,"whatToTrigger":999}],
                  "filters":[{"id":30,"name":"Pictures","filters":"+*.jpg"}],
                  "metadata":{"version":1}
                }
                """.trimIndent()
            Importer.importJson(legacy, context)

            DatabaseHandler(context).use { db ->
                val task = db.getTask(10L)!!
                assertEquals("Photos", task.title)
                assertEquals(2, task.direction)
                assertEquals(30L, task.filterId)
                assertEquals(999L, task.onFailFollowup)
                assertEquals(10L, db.getTask(11L)!!.onSuccessFollowup)
                val trigger = db.getTrigger(20L)!!
                assertFalse(trigger.isEnabled)
                assertEquals(999L, trigger.triggerTarget)
            }
        }
}
