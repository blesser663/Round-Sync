package ca.pkay.rcloneexplorer.data

import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TaskDirectionUpdateTest {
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

    private fun baseTask(title: String = "Original"): Task =
        Task(0).apply {
            this.title = title
            remoteId = "drive"
            remoteType = 3
            remotePath = "remote"
            localPath = "local"
            direction = 5
        }

    @Test
    fun directionOnlyConditionalUpdatePreservesUnrelatedConcurrentEdits() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created = db.createTask(baseTask())
                val expected = db.getTask(created.id)!!
                val concurrentEdit =
                    expected.duplicate().apply {
                        title = "Edited concurrently"
                        wifionly = true
                        onFailFollowup = null
                        onSuccessFollowup = 9L
                    }
                db.updateTask(concurrentEdit)

                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = expected,
                        newDirection = 6,
                    ),
                )

                val stored = db.getTask(created.id)!!
                assertEquals(6, stored.direction)
                assertEquals("Edited concurrently", stored.title)
                assertEquals(true, stored.wifionly)
                assertNull(stored.onFailFollowup)
                assertEquals(9L, stored.onSuccessFollowup)
            }
        }

    @Test
    fun changesToSynchronizationIdentityPreventTransitionAndArePreserved() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter = Filter(0).apply { title = "Filter" }
                db.createFilter(filter)
                val edits: List<Pair<String, (Task, Long) -> Unit>> =
                    listOf(
                        "remoteId" to { task, _ -> task.remoteId = "other" },
                        "remoteType" to { task, _ -> task.remoteType = 4 },
                        "remotePath" to { task, _ -> task.remotePath = "remote/edited" },
                        "localPath" to { task, _ -> task.localPath = "local/edited" },
                        "md5sum" to { task, _ -> task.md5sum = true },
                        "filterId" to { task, filterId -> task.filterId = filterId },
                        "deleteExcluded" to { task, _ -> task.deleteExcluded = true },
                    )
                edits.forEachIndexed { index, (field, mutate) ->
                    val created = db.createTask(baseTask(title = "Task $index"))
                    val expected = db.getTask(created.id)!!
                    val edited = expected.duplicate().apply { mutate(this, filter.id) }
                    db.updateTask(edited)

                    assertEquals(
                        "Transition should be rejected after $field changed",
                        0,
                        db.updateTaskDirectionIfCurrent(
                            expectedTask = expected,
                            newDirection = 6,
                        ),
                    )
                    val stored = db.getTask(created.id)!!
                    assertEquals("$field edit should keep direction", 5, stored.direction)
                    assertEquals(
                        "$field edit should be preserved",
                        edited.syncIdentityValue(field),
                        stored.syncIdentityValue(field),
                    )
                }
            }
        }

    private fun Task.syncIdentityValue(field: String): Any? =
        when (field) {
            "remoteId" -> remoteId
            "remoteType" -> remoteType
            "remotePath" -> remotePath
            "localPath" -> localPath
            "md5sum" -> md5sum
            "filterId" -> filterId
            "deleteExcluded" -> deleteExcluded
            else -> error("unknown field $field")
        }

    @Test
    fun matchingNonNullIdentityValuesAllowConditionalUpdate() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter = Filter(0).apply { title = "Filter" }
                db.createFilter(filter)
                val created =
                    db.createTask(
                        baseTask().apply {
                            filterId = filter.id
                        },
                    )
                val expected = db.getTask(created.id)!!

                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = expected,
                        newDirection = 6,
                    ),
                )
                val stored = db.getTask(created.id)!!
                assertEquals(6, stored.direction)
                assertEquals(filter.id, stored.filterId)
            }
        }

    @Test
    fun editorUpdatePreservesPromotedDirectionAndAppliesOtherFields() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created = db.createTask(baseTask())
                val expected = db.getTask(created.id)!!
                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = expected,
                        newDirection = 6,
                    ),
                )

                val editorTask =
                    expected.duplicate().apply {
                        title = "Edited after promotion"
                        localPath = "local/edited"
                        direction = 5
                    }
                assertEquals(1, db.updateTaskPreservingDirection(editorTask))

                val stored = db.getTask(created.id)!!
                assertEquals(6, stored.direction)
                assertEquals("Edited after promotion", stored.title)
                assertEquals("local/edited", stored.localPath)
            }
        }

    @Test
    fun wrongExpectedDirectionAndDeletedRowsAreNotUpdatedOrRecreated() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created =
                    db.createTask(
                        baseTask().apply {
                            direction = 6
                        },
                    )
                val expected =
                    db.getTask(created.id)!!.duplicate().apply {
                        direction = 5
                    }

                assertEquals(
                    0,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = expected,
                        newDirection = 6,
                    ),
                )
                assertEquals(6, db.getTask(created.id)!!.direction)

                assertEquals(1, db.deleteTask(created.id))
                assertEquals(
                    0,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = expected,
                        newDirection = 6,
                    ),
                )
                assertNull(db.getTask(created.id))
                assertEquals(0, db.allTasks.size)
            }
        }
}
