@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Database

import ca.pkay.rcloneexplorer.Database.json.Exporter
import ca.pkay.rcloneexplorer.Database.json.Importer
import ca.pkay.rcloneexplorer.Items.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class SftpTaskPersistenceTest {
    private companion object {
        const val SFTP = 28
    }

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

    private fun sftpTask(
        title: String,
        path: String,
        rootMode: Boolean?,
    ): Task =
        Task(0).apply {
            this.title = title
            remoteId = "drive"
            remoteType = SFTP
            remotePath = path
            localPath = "/local/$title"
            direction = 1
            remoteRootMode = rootMode
        }

    @Test
    fun remoteRootModePersistsAcrossRoomReopenWithoutInventingLegacyIntent() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                db.createTask(sftpTask("home", "/photos", rootMode = false))
                db.createTask(sftpTask("root", "/photos", rootMode = true))
                db.createTask(sftpTask("legacy", "/photos", rootMode = null))
            }
            AppDatabase.clearInstanceForTest()

            DatabaseHandler(context).use { db ->
                val stored = db.allTasks.associateBy { it.title }
                assertEquals(false, stored.getValue("home").remoteRootMode)
                assertEquals(true, stored.getValue("root").remoteRootMode)
                assertNull(stored.getValue("legacy").remoteRootMode)
                assertEquals("/photos", stored.getValue("legacy").remotePath)
            }
        }

    @Test
    fun backupExportAndImportPreserveExplicitRootModeAndLegacyNull() =
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                db.createTask(sftpTask("home", "/drive", rootMode = false))
                db.createTask(sftpTask("root", "/", rootMode = true))
                db.createTask(sftpTask("legacy", "/photos", rootMode = null))
            }

            val exported = Exporter.create(context)
            val exportedTasks =
                JSONObject(exported)
                    .getJSONArray("tasks")
                    .let { tasks ->
                        (0 until tasks.length())
                            .map { tasks.getJSONObject(it) }
                            .associateBy { it.getString("title") }
                    }
            assertFalse(exportedTasks.getValue("home").getBoolean("remoteRootMode"))
            assertEquals(true, exportedTasks.getValue("root").getBoolean("remoteRootMode"))
            assertFalse(exportedTasks.getValue("legacy").has("remoteRootMode"))

            DatabaseHandler(context).use { db ->
                db.allTasks.forEach { db.deleteTask(it.id) }
                assertEquals(0, db.allTasks.size)
            }
            Importer.importJson(exported, context)
            AppDatabase.clearInstanceForTest()

            DatabaseHandler(context).use { db ->
                val restored = db.allTasks.associateBy { it.title }
                assertEquals(3, restored.size)
                assertEquals("/drive", restored.getValue("home").remotePath)
                assertEquals(false, restored.getValue("home").remoteRootMode)
                assertEquals("/", restored.getValue("root").remotePath)
                assertEquals(true, restored.getValue("root").remoteRootMode)
                assertEquals("/photos", restored.getValue("legacy").remotePath)
                assertNull(restored.getValue("legacy").remoteRootMode)
            }
        }

    @Test
    fun legacyBackupWithoutRootModeImportsWithoutChangingTheStoredPath() =
        runBlocking(Dispatchers.IO) {
            val legacy =
                """
                {
                  "tasks":[{
                    "id":50,
                    "title":"Legacy SFTP",
                    "remoteId":"drive",
                    "remoteType":$SFTP,
                    "remotePath":"/photos",
                    "localPath":"/local/photos",
                    "direction":1
                  }],
                  "trigger":[],
                  "filters":[]
                }
                """.trimIndent()

            Importer.importJson(legacy, context)

            DatabaseHandler(context).use { db ->
                val task = db.getTask(50L)!!
                assertEquals("/photos", task.remotePath)
                assertEquals("drive", task.remoteId)
                assertNull(task.remoteRootMode)
            }
        }
}
