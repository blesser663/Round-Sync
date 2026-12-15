@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class ConfigBackupManagerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        prefs.edit().clear().commit()
        Robolectric.setupContentProvider(FakeZipProvider::class.java, AUTHORITY)
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        File(context.filesDir, "rclone.conf-tmp").delete()
        prefs.edit().clear().commit()
    }

    @Test
    fun zipImportReplacesConfigurationDatabaseAndPreferences() =
        runBlocking(Dispatchers.IO) {
            seedLiveState()
            val uri =
                registerZip(
                    zipBytes(
                        mapOf(
                            "rclone.conf" to "[new]\ntype = local\n",
                            "rcx.json" to IMPORTED_DATABASE_JSON,
                            "rcx.prefs" to importedPreferencesJson(),
                        ),
                    ),
                )

            val result = manager().import(uri)

            assertEquals(ConfigBackupManager.ImportResult.Success, result)
            assertEquals("[new]\ntype = local\n", configFile.readText())
            val tasks = DatabaseHandler(context).use { it.allTasks }
            assertEquals(1, tasks.size)
            assertEquals(77L, tasks.single().id)
            assertEquals("Imported task", tasks.single().title)
            assertFalse(prefs.getBoolean(context.getString(R.string.pref_key_show_thumbnails), true))
            assertEquals("new.example", prefs.getString(context.getString(R.string.pref_key_proxy_host), null))
            assertEquals("1", prefs.getString(context.getString(R.string.pref_key_theme), null))
            assertTrue(prefs.getBoolean(context.getString(R.string.pref_key_logs), false))
        }

    @Test
    fun zipMissingConfigFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rclone.conf"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun corruptZipArchiveFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = Uri.parse("content://$AUTHORITY/${System.nanoTime()}.zip")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
                ByteArrayInputStream("not a zip archive".toByteArray())
            }
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidConfigFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager(validConfig = false).import(registerZip(zipBytes(validEntries())))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_CONF),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipMissingDatabaseJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rcx.json"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidDatabaseJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries(database = """{"tasks":[]}""")))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipMissingPreferencesFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val result = manager().import(registerZip(zipBytes(validEntries().minus("rcx.prefs"))))
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_NO_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidPreferencesJsonFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries(preferences = "{not-json")))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun zipInvalidThemeFailsWithoutChangingLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val badPreferences =
                JSONObject(importedPreferencesJson())
                    .put("isDarkTheme", "not-a-theme")
                    .toString()
            val uri = registerZip(zipBytes(validEntries(preferences = badPreferences)))
            val result = manager().import(uri)
            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    @Test
    fun failedPreferencesCommitRollsBackAllLiveState() =
        runBlocking(Dispatchers.IO) {
            val snapshot = seedLiveState()
            val uri = registerZip(zipBytes(validEntries()))
            val failingManager =
                manager(
                    preferencesImporter = { _, target ->
                        PreferenceManager
                            .getDefaultSharedPreferences(target)
                            .edit()
                            .putBoolean(target.getString(R.string.pref_key_logs), true)
                            .putString(target.getString(R.string.pref_key_proxy_host), "partial.example")
                            .commit()
                        throw IOException("simulated preferences failure")
                    },
                )

            val result = failingManager.import(uri)

            assertEquals(
                ConfigBackupManager.ImportResult.Failure(ConfigBackupManager.ImportFailure.UNSPECIFIED),
                result,
            )
            assertLiveStateUnchanged(snapshot)
        }

    private fun seedLiveState(): Map<String, Any?> {
        configFile.writeText("[old]\ntype = local\n")
        DatabaseHandler(context).use { db ->
            db.createTask(Task(0).apply { title = "Original task" })
        }
        prefs
            .edit()
            .putBoolean(context.getString(R.string.pref_key_show_thumbnails), true)
            .putString(context.getString(R.string.pref_key_proxy_host), "old.example")
            .putString(context.getString(R.string.pref_key_theme), "0")
            .putString("unrelated_pref", "keep")
            .putStringSet("unrelated_set", setOf("a", "b"))
            .commit()
        val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
        return mapOf(
            "config" to configFile.readText(),
            "database" to tasks,
            "preferences" to prefs.all.toMap(),
        )
    }

    private fun assertLiveStateUnchanged(snapshot: Map<String, Any?>) {
        assertEquals(snapshot["config"], configFile.readText())
        val tasks = DatabaseHandler(context).use { db -> db.allTasks.map { it.id to it.title } }
        assertEquals(snapshot["database"], tasks)
        assertEquals(snapshot["preferences"], prefs.all.toMap())
    }

    private fun validEntries(
        config: String = "[new]\ntype = local\n",
        database: String = IMPORTED_DATABASE_JSON,
        preferences: String = importedPreferencesJson(),
    ): Map<String, String> =
        mapOf(
            "rclone.conf" to config,
            "rcx.json" to database,
            "rcx.prefs" to preferences,
        )

    private fun importedPreferencesJson(): String =
        JSONObject(SharedPreferencesBackup.export(context))
            .put("showThumbnails", false)
            .put("proxyHost", "new.example")
            .put("proxyPort", 3128)
            .put("isDarkTheme", "1")
            .put("useLogs", true)
            .toString()

    private fun zipBytes(entries: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun registerZip(bytes: ByteArray): Uri {
        val uri = Uri.parse("content://$AUTHORITY/${System.nanoTime()}.zip")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    private fun manager(
        validConfig: Boolean = true,
        preferencesImporter: (suspend (String, Context) -> Unit)? = null,
    ): ConfigBackupManager {
        val rclone =
            Rclone(
                context,
                ProcessExecutor { _, _ ->
                    if (validConfig) {
                        ProcessBuilder("sh", "-c", "exit 0").start()
                    } else {
                        ProcessBuilder("sh", "-c", "printf 'could not parse line' >&2; exit 1").start()
                    }
                },
            )
        return if (preferencesImporter == null) {
            ConfigBackupManager(context, rclone)
        } else {
            ConfigBackupManager(context, rclone, preferencesImporter = preferencesImporter)
        }
    }

    @Suppress("LongParameterList")
    class FakeZipProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun getType(uri: Uri): String = "application/zip"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private companion object {
        const val AUTHORITY = "ca.pkay.rcloneexplorer.test.backup"
        const val IMPORTED_DATABASE_JSON =
            """{"tasks":[{"id":77,"name":"Imported task","syncDirection":2}],"trigger":[],"filters":[]}"""
    }
}
