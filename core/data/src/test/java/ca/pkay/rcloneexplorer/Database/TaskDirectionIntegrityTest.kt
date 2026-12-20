@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.LocalDataRepository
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
class TaskDirectionIntegrityTest {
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

    private fun baseTask(): Task =
        Task(0).apply {
            title = "Photos"
            remoteId = "drive"
            remoteType = 3
            remotePath = "photos"
            localPath = "/local/photos"
            direction = 1
        }

    @Test
    fun staleIdentityUpdateCannotOverwriteConcurrentDirectionChange() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val original = db.createTask(baseTask())
                val expectedIdentity = original.syncIdentity()
                db.updateTask(original.duplicate().apply { direction = 3 })

                val staleTask =
                    original.duplicate().apply {
                        remotePath = "new-photos"
                    }
                assertEquals(
                    0,
                    db.updateTaskIfIdentityCurrent(staleTask, expectedIdentity),
                )

                val stored = db.getTask(original.id)!!
                assertEquals(3, stored.direction)
                assertEquals("photos", stored.remotePath)
            }
        }

    @Test
    fun explicitExpectedDirectionControlsConditionalUpdate() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val original = db.createTask(baseTask())
                val expectedIdentity = original.syncIdentity()
                db.updateTask(original.duplicate().apply { direction = 3 })
                val edited =
                    original.duplicate().apply {
                        title = "Renamed"
                        direction = 3
                    }

                assertEquals(
                    0,
                    db.updateTaskIfIdentityCurrent(
                        taskToUpdate = edited,
                        expectedIdentity = expectedIdentity,
                        expectedDirection = 1,
                    ),
                )
                assertEquals("Photos", db.getTask(original.id)!!.title)

                assertEquals(
                    1,
                    db.updateTaskIfIdentityCurrent(
                        taskToUpdate = edited,
                        expectedIdentity = expectedIdentity,
                        expectedDirection = 3,
                    ),
                )
                val stored = db.getTask(original.id)!!
                assertEquals("Renamed", stored.title)
                assertEquals(3, stored.direction)
            }
        }

    @Test
    fun filterUpdateReturnsAffectedRowsAndResetsRulesOnlyForExistingRows() =
        runBlocking(Dispatchers.IO) {
            val repository = LocalDataRepository(context)
            val existing =
                repository.createFilter(
                    Filter(0).apply {
                        title = "Before"
                        setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
                    },
                )
            val affectedTask =
                repository.createTask(
                    baseTask().apply {
                        filterId = existing.id
                        direction = 6
                    },
                )
            val deleted = repository.createFilter(Filter(0).apply { title = "Deleted" })
            assertEquals(1, repository.deleteFilter(deleted.id))

            assertEquals(
                1,
                repository.updateFilter(existing.duplicate().apply { title = "Renamed" }),
            )
            assertEquals("Renamed", repository.getFilter(existing.id)!!.title)
            assertEquals(6, repository.getTask(affectedTask.id)!!.direction)

            assertEquals(
                1,
                repository.updateFilter(
                    existing.duplicate().apply {
                        title = "Renamed"
                        setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")))
                    },
                ),
            )
            assertEquals(5, repository.getTask(affectedTask.id)!!.direction)

            assertEquals(
                0,
                repository.updateFilter(deleted.duplicate().apply { title = "Ghost" }),
            )
            assertNull(repository.getFilter(deleted.id))
        }
}
