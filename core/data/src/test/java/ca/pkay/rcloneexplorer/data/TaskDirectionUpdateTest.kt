package ca.pkay.rcloneexplorer.data

import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.sync.syncIdentity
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
                        "remoteRootMode" to { task, _ -> task.remoteRootMode = true },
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
            "remoteRootMode" -> remoteRootMode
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
                        wifionly = true
                        onSuccessFollowup = 9L
                        direction = 5
                    }
                assertEquals(1, db.updateTaskPreservingDirection(editorTask))

                val stored = db.getTask(created.id)!!
                assertEquals(6, stored.direction)
                assertEquals("Edited after promotion", stored.title)
                assertEquals(true, stored.wifionly)
                assertEquals(9L, stored.onSuccessFollowup)
                assertEquals("local", stored.localPath)
            }
        }

    @Test
    fun staleEditorUpdateRejectsNewerIdentityWithoutOverwritingPromotedDirection() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created = db.createTask(baseTask())
                val staleEditorTask =
                    db.getTask(created.id)!!.duplicate().apply {
                        title = "Stale title"
                    }
                val newerConfig =
                    db.getTask(created.id)!!.duplicate().apply {
                        remotePath = "remote/new"
                        localPath = "local/new"
                        md5sum = true
                    }
                db.updateTask(newerConfig)
                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = db.getTask(created.id)!!,
                        newDirection = 6,
                    ),
                )

                assertEquals(0, db.updateTaskPreservingDirection(staleEditorTask))

                val stored = db.getTask(created.id)!!
                assertEquals("Original", stored.title)
                assertEquals("remote/new", stored.remotePath)
                assertEquals("local/new", stored.localPath)
                assertEquals(true, stored.md5sum)
                assertEquals(6, stored.direction)
            }
        }

    @Test
    fun identityChangingEditorUpdateOnlyAppliesWhenExpectedIdentityStillMatches() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created = db.createTask(baseTask())
                val expected = db.getTask(created.id)!!
                val otherWriter =
                    expected.duplicate().apply {
                        localPath = "local/other"
                    }
                db.updateTask(otherWriter)

                val staleTask =
                    expected.duplicate().apply {
                        title = "Stale"
                        localPath = "local/stale"
                        direction = 5
                    }
                assertEquals(
                    0,
                    db.updateTaskIfIdentityCurrent(
                        taskToUpdate = staleTask,
                        expectedIdentity = expected.syncIdentity(),
                    ),
                )
                val afterConflict = db.getTask(created.id)!!
                assertEquals("Original", afterConflict.title)
                assertEquals("local/other", afterConflict.localPath)
                assertEquals(5, afterConflict.direction)

                val current = db.getTask(created.id)!!
                val updated =
                    current.duplicate().apply {
                        title = "Updated"
                        localPath = "local/final"
                        direction = 6
                    }
                assertEquals(
                    1,
                    db.updateTaskIfIdentityCurrent(
                        taskToUpdate = updated,
                        expectedIdentity = current.syncIdentity(),
                    ),
                )
                val stored = db.getTask(created.id)!!
                assertEquals("Updated", stored.title)
                assertEquals("local/final", stored.localPath)
                assertEquals(6, stored.direction)
            }
        }

    @Test
    fun editorUpdateWithUnchangedIdentityStillPreservesConcurrentDirectionTransition() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created = db.createTask(baseTask())
                val editorSnapshot = db.getTask(created.id)!!
                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = editorSnapshot,
                        newDirection = 6,
                    ),
                )

                val titleEdit =
                    editorSnapshot.duplicate().apply {
                        title = "Renamed during sync"
                        direction = 5
                    }
                assertEquals(1, db.updateTaskPreservingDirection(titleEdit))

                val stored = db.getTask(created.id)!!
                assertEquals("Renamed during sync", stored.title)
                assertEquals(6, stored.direction)
                assertNull(stored.filterId)
            }
        }

    @Test
    fun nullableFilterIdentityMismatchRejectsStaleEditorUpdateAndDirectionTransition() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val filter = Filter(0).apply { title = "Filter" }
                db.createFilter(filter)
                val created = db.createTask(baseTask())
                val staleSnapshot = db.getTask(created.id)!!
                val filterEdit =
                    staleSnapshot.duplicate().apply {
                        filterId = filter.id
                    }
                db.updateTask(filterEdit)

                assertEquals(0, db.updateTaskPreservingDirection(staleSnapshot))
                val afterStaleEditor = db.getTask(created.id)!!
                assertEquals(filter.id, afterStaleEditor.filterId)
                assertEquals("Original", afterStaleEditor.title)
                assertEquals(
                    0,
                    db.updateTaskDirectionIfCurrent(
                        expectedTask = staleSnapshot,
                        newDirection = 6,
                    ),
                )
                assertEquals(5, db.getTask(created.id)!!.direction)
            }
        }

    @Test
    fun localRepositoryEditorUpdatesAreIdentityConditional() =
        runBlocking(Dispatchers.IO) {
            val repository = LocalDataRepository(context)
            val created = repository.createTask(baseTask())
            val expected = repository.getTask(created.id)!!
            val stale =
                expected.duplicate().apply {
                    title = "Stale"
                    localPath = "local/stale"
                    direction = 5
                }
            val newer =
                expected.duplicate().apply {
                    localPath = "local/new"
                }
            repository.updateTask(newer)

            assertEquals(0, repository.updateTaskPreservingDirection(stale))
            assertEquals(0, repository.updateTaskIfIdentityCurrent(stale, expected.syncIdentity()))

            val stored = repository.getTask(created.id)!!
            assertEquals("Original", stored.title)
            assertEquals("local/new", stored.localPath)
            assertEquals(5, stored.direction)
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
