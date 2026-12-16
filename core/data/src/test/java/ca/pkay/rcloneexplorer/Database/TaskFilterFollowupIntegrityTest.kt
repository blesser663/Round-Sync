package ca.pkay.rcloneexplorer.Database

import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.After
import org.junit.Assert.assertEquals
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
class TaskFilterFollowupIntegrityTest {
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
    fun deletingReferencedFilterIsRejectedWithoutClearingTaskFilter() =
        runBlocking(Dispatchers.IO) {
            val repository = LocalDataRepository(context)
            val filter = repository.createFilter(Filter(0).apply { title = "Protected" })
            val task =
                repository.createTask(
                    Task(0).apply {
                        title = "Dependent"
                        filterId = filter.id
                    },
                )

            assertEquals(0, repository.deleteFilter(filter.id))
            assertNotNull(repository.getFilter(filter.id))
            assertEquals(filter.id, repository.getTask(task.id)!!.filterId)

            assertEquals(1, repository.deleteTask(task.id))
            assertEquals(1, repository.deleteFilter(filter.id))
            assertNull(repository.getFilter(filter.id))
        }

    @Test
    fun editingFilterRulesResetsOnlyAffectedIncrementalBisyncTasks() =
        runBlocking(Dispatchers.IO) {
            val repository = LocalDataRepository(context)
            val referenced =
                repository.createFilter(
                    Filter(0).apply {
                        title = "Referenced"
                        setFilters(listOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")))
                    },
                )
            val other = repository.createFilter(Filter(0).apply { title = "Other" })
            val affected =
                repository.createTask(
                    Task(0).apply {
                        title = "Affected"
                        filterId = referenced.id
                        direction = 6
                    },
                )
            val unaffected =
                repository.createTask(
                    Task(0).apply {
                        title = "Unaffected"
                        filterId = other.id
                        direction = 6
                    },
                )
            val alreadyInitial =
                repository.createTask(
                    Task(0).apply {
                        title = "Already initial"
                        filterId = referenced.id
                        direction = 5
                    },
                )

            repository.updateFilter(referenced.duplicate().apply { title = "Renamed" })
            assertEquals(6, repository.getTask(affected.id)!!.direction)
            assertEquals(6, repository.getTask(unaffected.id)!!.direction)
            assertEquals(5, repository.getTask(alreadyInitial.id)!!.direction)

            repository.updateFilter(
                referenced.duplicate().apply {
                    title = "Renamed"
                    setFilters(listOf(FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")))
                },
            )
            assertEquals(5, repository.getTask(affected.id)!!.direction)
            assertEquals(6, repository.getTask(unaffected.id)!!.direction)
            assertEquals(5, repository.getTask(alreadyInitial.id)!!.direction)
        }

    @Test
    fun backupReplacementRejectsMissingFilterReferencesAndPreservesExplicitFilterFreeTasks() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val existingFilter = db.createFilter(Filter(0).apply { title = "Existing" })
                val existingTask =
                    db.createTask(
                        Task(0).apply {
                            title = "Existing task"
                            filterId = existingFilter.id
                        },
                    )

                val failure =
                    runCatching {
                        db.replaceFromBackup(
                            tasks =
                                listOf(
                                    Task(100).apply {
                                        title = "Missing filter reference"
                                        filterId = 999L
                                    },
                                ),
                            triggers = emptyList(),
                            filters = listOf(Filter(300).apply { title = "Unrelated" }),
                        )
                    }.exceptionOrNull()
                assertTrue("Expected rejection but got $failure", failure is IllegalArgumentException)
                assertEquals("Existing task", db.getTask(existingTask.id)!!.title)
                assertEquals(existingFilter.id, db.getTask(existingTask.id)!!.filterId)
                assertNull(db.getTask(100L))
                assertNotNull(db.getFilter(existingFilter.id))

                db.replaceFromBackup(
                    tasks =
                        listOf(
                            Task(101).apply {
                                title = "Explicitly unfiltered"
                                filterId = null
                            },
                        ),
                    triggers = emptyList(),
                    filters = emptyList(),
                )
                assertNull(db.getTask(101L)!!.filterId)
            }
        }

    @Test
    fun backupReplacementRejectsCyclesAndPreservesAcyclicChains() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                val existing = db.createTask(Task(0).apply { title = "Existing" })

                val mixedCycle =
                    runCatching {
                        db.replaceFromBackup(
                            tasks =
                                listOf(
                                    Task(100).apply {
                                        title = "A"
                                        onSuccessFollowup = 101L
                                    },
                                    Task(101).apply {
                                        title = "B"
                                        onFailFollowup = 100L
                                    },
                                ),
                            triggers = emptyList(),
                            filters = emptyList(),
                        )
                    }.exceptionOrNull()
                assertTrue("Expected cycle rejection but got $mixedCycle", mixedCycle is IllegalArgumentException)
                assertEquals("Existing", db.getTask(existing.id)!!.title)
                assertNull(db.getTask(100L))

                val selfCycle =
                    runCatching {
                        db.replaceFromBackup(
                            tasks =
                                listOf(
                                    Task(102).apply {
                                        title = "Self"
                                        onFailFollowup = 102L
                                    },
                                ),
                            triggers = emptyList(),
                            filters = emptyList(),
                        )
                    }.exceptionOrNull()
                assertTrue("Expected self-cycle rejection but got $selfCycle", selfCycle is IllegalArgumentException)
                assertNull(db.getTask(102L))

                db.replaceFromBackup(
                    tasks =
                        listOf(
                            Task(100).apply {
                                title = "A"
                                onSuccessFollowup = 101L
                            },
                            Task(101).apply {
                                title = "B"
                                onFailFollowup = 103L
                            },
                            Task(103).apply {
                                title = "C"
                                onFailFollowup = -1L
                            },
                        ),
                    triggers = emptyList(),
                    filters = emptyList(),
                )
                assertEquals(101L, db.getTask(100L)!!.onSuccessFollowup)
                assertEquals(103L, db.getTask(101L)!!.onFailFollowup)
                assertEquals(-1L, db.getTask(103L)!!.onFailFollowup)
            }
        }

    @Test
    fun backupDecodeAndImporterRejectMissingFiltersAndCycles() =
        runBlocking(Dispatchers.IO) {
            val missingFilter =
                """{"tasks":[{"id":10,"name":"Missing","filterId":99}],"trigger":[],"filters":[]}"""
            val cycle =
                """{"tasks":[{"id":10,"name":"A","onSuccessFollowup":11},""" +
                    """{"id":11,"name":"B","onFailFollowup":10}],"trigger":[],"filters":[]}"""
            assertTrue(runCatching { DatabaseBackup.decode(missingFilter) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { DatabaseBackup.decode(cycle) }.exceptionOrNull() is IllegalArgumentException)

            DatabaseHandler(context).use { db ->
                db.createTask(Task(0).apply { title = "Original" })
            }
            for (invalid in listOf(missingFilter, cycle)) {
                val failure = runCatching { Importer.importJson(invalid, context) }.exceptionOrNull()
                assertTrue("Expected JSONException for $invalid but got $failure", failure is JSONException)
                DatabaseHandler(context).use { db ->
                    assertEquals(listOf("Original"), db.allTasks.map { it.title })
                }
            }
        }
}
