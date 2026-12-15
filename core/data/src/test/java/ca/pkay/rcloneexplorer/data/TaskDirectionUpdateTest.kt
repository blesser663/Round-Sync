package ca.pkay.rcloneexplorer.data

import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.DatabaseInfo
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

    @Test
    fun directionOnlyConditionalUpdatePreservesConcurrentEdits() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created =
                    db.createTask(
                        Task(0).apply {
                            title = "Original"
                            remoteId = "drive"
                            remoteType = 3
                            remotePath = "remote"
                            localPath = "local"
                            direction = 5
                        },
                    )
                val concurrentEdit =
                    db.getTask(created.id)!!.duplicate().apply {
                        title = "Edited concurrently"
                        localPath = "local/edited"
                        filterId = null
                        onFailFollowup = null
                        onSuccessFollowup = 9L
                    }
                db.updateTask(concurrentEdit)

                assertEquals(
                    1,
                    db.updateTaskDirectionIfCurrent(
                        id = created.id,
                        expectedDirection = 5,
                        newDirection = 6,
                    ),
                )

                val stored = db.getTask(created.id)!!
                assertEquals(6, stored.direction)
                assertEquals("Edited concurrently", stored.title)
                assertEquals("local/edited", stored.localPath)
                assertNull(stored.filterId)
                assertNull(stored.onFailFollowup)
                assertEquals(9L, stored.onSuccessFollowup)
            }
        }

    @Test
    fun wrongExpectedDirectionAndDeletedRowsAreNotUpdatedOrRecreated() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val created =
                    db.createTask(
                        Task(0).apply {
                            title = "Task"
                            remoteId = "drive"
                            remotePath = "remote"
                            localPath = "local"
                            direction = 6
                        },
                    )

                assertEquals(
                    0,
                    db.updateTaskDirectionIfCurrent(
                        id = created.id,
                        expectedDirection = 5,
                        newDirection = 6,
                    ),
                )
                assertEquals(6, db.getTask(created.id)!!.direction)

                assertEquals(1, db.deleteTask(created.id))
                assertEquals(
                    0,
                    db.updateTaskDirectionIfCurrent(
                        id = created.id,
                        expectedDirection = 6,
                        newDirection = 5,
                    ),
                )
                assertNull(db.getTask(created.id))
                assertEquals(0, db.allTasks.size)
            }
        }
}
