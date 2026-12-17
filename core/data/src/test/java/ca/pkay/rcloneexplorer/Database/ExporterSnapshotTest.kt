@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.entity.FilterEntity
import ca.pkay.rcloneexplorer.Database.entity.TaskEntity
import ca.pkay.rcloneexplorer.Database.entity.TriggerEntity
import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ExporterSnapshotTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
        runBlocking(Dispatchers.IO) {
            val database = AppDatabase.getInstance(context)
            database.runInTransaction {
                database.filterDao().insert(FilterEntity(id = 7L, title = "Old filter", filters = "+*.jpg"))
                database.taskDao().insert(
                    TaskEntity(
                        id = 5L,
                        title = "Old task",
                        remoteId = "drive",
                        remoteType = 1,
                        remotePath = "remote",
                        localPath = "local",
                        filterId = 7L,
                    ),
                )
                database.triggerDao().insert(
                    TriggerEntity(
                        id = 9L,
                        title = "Old trigger",
                        enabled = 1,
                        time = 600,
                        weekdays = 0b00111111,
                        target = 5L,
                        type = 0,
                    ),
                )
            }
        }
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(DatabaseInfo.DATABASE_NAME)
    }

    @Test
    fun backupSnapshotIsConsistentWhenTaskTriggerAndFilterAreEditedDuringExport() =
        runBlocking(Dispatchers.IO) {
            val database = AppDatabase.getInstance(context)
            val tasksRead = CountDownLatch(1)
            val writerStarted = CountDownLatch(1)
            val writerDone = CountDownLatch(1)
            var writer: Thread? = null
            var snapshot: DatabaseBackup? = null
            try {
                writer =
                    thread(name = "exporter-snapshot-writer") {
                        assertTrue(tasksRead.await(5, TimeUnit.SECONDS))
                        writerStarted.countDown()
                        val sqlite = database.openHelper.writableDatabase
                        sqlite.beginTransactionNonExclusive()
                        try {
                            sqlite.execSQL("UPDATE task_table SET task_title = 'New task' WHERE task_id = 5")
                            sqlite.execSQL(
                                "UPDATE trigger_table SET trigger_title = 'New trigger' WHERE trigger_id = 9",
                            )
                            sqlite.execSQL("UPDATE filter_table SET filter_title = 'New filter' WHERE filter_id = 7")
                            sqlite.setTransactionSuccessful()
                        } finally {
                            sqlite.endTransaction()
                        }
                        writerDone.countDown()
                    }

                DatabaseHandler(context).use { db ->
                    snapshot =
                        db.createBackupSnapshot {
                            // All three reads must share one Room transaction. If
                            // the edits commit while this transaction is open, the
                            // snapshot still represents the state from its first read.
                            assertTrue(database.inTransaction())
                            tasksRead.countDown()
                            assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
                            // Give the concurrent edit a chance to commit between reads.
                            writerDone.await(200, TimeUnit.MILLISECONDS)
                        }
                }
            } finally {
                writer?.join(5_000)
            }

            val captured = requireNotNull(snapshot)
            assertEquals("Old task", captured.tasks.single().title)
            assertEquals("Old trigger", captured.triggers.single().title)
            assertEquals("Old filter", captured.filters.single().title)
            assertTrue(writerDone.await(5, TimeUnit.SECONDS))
            assertTrue(!writer!!.isAlive)
            DatabaseHandler(context).use { db ->
                assertEquals("New task", db.getTask(5L)!!.title)
                assertEquals("New trigger", db.getTrigger(9L)!!.title)
                assertEquals("New filter", db.getFilter(7L)!!.title)
            }
        }
}
