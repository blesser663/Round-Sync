package ca.pkay.rcloneexplorer

import android.content.Context
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import ca.pkay.rcloneexplorer.config.ConfigBackupState
import ca.pkay.rcloneexplorer.config.SharedPreferencesBackup
import ca.pkay.rcloneexplorer.preferences.SettingsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ConfigBackupInstrumentedTest {
    @Test(timeout = 120000)
    fun exportAndImportRoundTripThroughFileProvider() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val rclone = Rclone(context)
            val configFile = File(context.filesDir, "rclone.conf")
            val originalState = ConfigBackupState.capture(configFile, context)
            val reportDir = File(context.cacheDir, "report").apply { mkdirs() }
            val suffix = System.nanoTime()
            val exported = File(reportDir, "e2e-backup-$suffix.zip")
            val invalid = File(reportDir, "e2e-invalid-$suffix.zip")
            try {
                val seededRemote = "e2e-backup-$suffix"
                val seededConfig = "[$seededRemote]\ntype = alias\nremote = /storage/emulated/0/Download\n"
                val seededHost = "e2e-backup-$suffix.example"
                val seededTaskTitle = "e2e-backup-task-$suffix"
                configFile.writeText(seededConfig)
                val seededTask =
                    DatabaseHandler(context).use { database ->
                        database.createTask(Task(0).apply { title = seededTaskTitle })
                    }
                SharedPreferencesBackup.importJson(
                    JSONObject()
                        .put("proxyHost", seededHost)
                        .put("showThumbnails", true)
                        .toString(),
                    context,
                )
                val authority = "${context.packageName}.fileprovider"
                val exportUri = FileProvider.getUriForFile(context, authority, exported)
                val manager = ConfigBackupManager(context, rclone)

                manager.export(exportUri)

                assertTrue(exported.isFile)
                val entries = readZipEntries(exported)
                assertEquals(setOf("rcx.json", "rcx.prefs", "rclone.conf"), entries.keys)
                assertEquals(seededConfig, entries.getValue("rclone.conf"))
                assertTrue(entries.getValue("rcx.json").contains(seededTaskTitle))
                val exportedPreferences = JSONObject(entries.getValue("rcx.prefs"))
                assertEquals(seededHost, exportedPreferences.getString("proxyHost"))
                assertTrue(exportedPreferences.getBoolean("showThumbnails"))

                // Mutate every part of the live state so the import must restore each one.
                configFile.writeText("[temporary]\ntype = alias\nremote = /\n")
                DatabaseHandler(context).use { database ->
                    database.createTask(Task(0).apply { title = "temporary-task-$suffix" })
                }
                SharedPreferencesBackup.importJson(
                    JSONObject()
                        .put("proxyHost", "temporary-$suffix.example")
                        .put("showThumbnails", false)
                        .toString(),
                    context,
                )

                val importResult = manager.import(exportUri)
                assertEquals(ConfigBackupManager.ImportResult.Success, importResult)
                assertEquals(seededConfig, configFile.readText())
                val restoredTasks = DatabaseHandler(context).use { it.allTasks }
                assertTrue(restoredTasks.any { it.id == seededTask.id && it.title == seededTaskTitle })
                assertFalse(restoredTasks.any { it.title == "temporary-task-$suffix" })
                val restoredSettings = SettingsStore(context).get()
                assertEquals(seededHost, restoredSettings.proxyHost)
                assertTrue(restoredSettings.showThumbnails)
                val preferences = PreferenceManager.getDefaultSharedPreferences(context)
                val proxyHostKey = context.getString(R.string.pref_key_proxy_host)
                val thumbnailsKey = context.getString(R.string.pref_key_show_thumbnails)
                assertEquals(seededHost, preferences.getString(proxyHostKey, null))
                assertTrue(preferences.getBoolean(thumbnailsKey, false))

                invalid.writeText("not a zip archive")
                val invalidUri = FileProvider.getUriForFile(context, authority, invalid)
                val invalidResult = manager.import(invalidUri)
                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(
                        ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF,
                    ),
                    invalidResult,
                )
                assertEquals(seededConfig, configFile.readText())
            } finally {
                exported.delete()
                invalid.delete()
                reportDir.delete()
                File(context.filesDir, "rclone.conf-tmp").delete()
                restoreBackupState(originalState, context)
            }
        }

    @Test(timeout = 120000)
    fun failurePathsPreserveLiveState() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val rclone = Rclone(context)
            val configFile = File(context.filesDir, "rclone.conf")
            val originalState = ConfigBackupState.capture(configFile, context)
            val reportDir = File(context.cacheDir, "report").apply { mkdirs() }
            val suffix = System.nanoTime()
            val authority = "${context.packageName}.fileprovider"
            val missingConfigArchive = File(reportDir, "e2e-missing-conf-$suffix.zip")
            val invalidPrefsArchive = File(reportDir, "e2e-invalid-prefs-$suffix.zip")
            val rollbackArchive = File(reportDir, "e2e-rollback-$suffix.zip")
            val archives = listOf(missingConfigArchive, invalidPrefsArchive, rollbackArchive)
            try {
                val live = seedLiveState(context, configFile, suffix)
                val validPreferences = SharedPreferencesBackup.export(context)
                val importedDatabase =
                    """{"tasks":[{"id":777,"name":"Imported task","syncDirection":2}],"trigger":[],"filters":[]}"""
                val importedConfig = "[e2e-imported-$suffix]\ntype = alias\nremote = /\n"

                writeZip(
                    missingConfigArchive,
                    mapOf("rcx.json" to importedDatabase, "rcx.prefs" to validPreferences),
                )
                val missingResult =
                    ConfigBackupManager(context, rclone).import(
                        FileProvider.getUriForFile(context, authority, missingConfigArchive),
                    )
                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(
                        ConfigBackupManager.ImportFailure.ZIP_MISSING_CONF,
                    ),
                    missingResult,
                )
                assertLiveState(context, configFile, live)

                writeZip(
                    invalidPrefsArchive,
                    mapOf(
                        "rclone.conf" to importedConfig,
                        "rcx.json" to importedDatabase,
                        "rcx.prefs" to """{"showThumbnails":true}""",
                    ),
                )
                val invalidPrefsResult =
                    ConfigBackupManager(context, rclone).import(
                        FileProvider.getUriForFile(context, authority, invalidPrefsArchive),
                    )
                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(
                        ConfigBackupManager.ImportFailure.ZIP_INVALID_JSON,
                    ),
                    invalidPrefsResult,
                )
                assertLiveState(context, configFile, live)

                writeZip(
                    rollbackArchive,
                    mapOf(
                        "rclone.conf" to importedConfig,
                        "rcx.json" to importedDatabase,
                        "rcx.prefs" to validPreferences,
                    ),
                )
                val failingManager =
                    ConfigBackupManager(
                        context = context,
                        rclone = rclone,
                        preferencesImporter = { _, _ ->
                            throw IOException("injected preferences failure")
                        },
                    )
                val rollbackResult =
                    failingManager.import(
                        FileProvider.getUriForFile(context, authority, rollbackArchive),
                    )
                assertEquals(
                    ConfigBackupManager.ImportResult.Failure(
                        ConfigBackupManager.ImportFailure.UNSPECIFIED,
                        rollbackFailed = false,
                    ),
                    rollbackResult,
                )
                assertLiveState(context, configFile, live)
            } finally {
                archives.forEach { archive -> archive.delete() }
                reportDir.delete()
                File(context.filesDir, "rclone.conf-tmp").delete()
                restoreBackupState(originalState, context)
            }
        }

    private data class LiveState(
        val config: String,
        val taskId: Long,
        val taskTitle: String,
        val proxyHost: String,
    )

    private suspend fun seedLiveState(
        context: Context,
        configFile: File,
        suffix: Long,
    ): LiveState {
        val config = "[e2e-live-$suffix]\ntype = alias\nremote = /storage/emulated/0/Download\n"
        configFile.writeText(config)
        val taskTitle = "e2e-live-task-$suffix"
        val task =
            DatabaseHandler(context).use { database ->
                database.createTask(Task(0).apply { title = taskTitle })
            }
        val proxyHost = "e2e-live-$suffix.example"
        SharedPreferencesBackup.importJson(
            JSONObject()
                .put("proxyHost", proxyHost)
                .put("showThumbnails", true)
                .toString(),
            context,
        )
        return LiveState(config, task.id, taskTitle, proxyHost)
    }

    private suspend fun assertLiveState(
        context: Context,
        configFile: File,
        state: LiveState,
    ) {
        assertEquals(state.config, configFile.readText())
        val tasks = DatabaseHandler(context).use { it.allTasks }
        assertTrue(tasks.any { it.id == state.taskId && it.title == state.taskTitle })
        assertFalse(tasks.any { it.title == "Imported task" })
        val settings = SettingsStore(context).get()
        assertEquals(state.proxyHost, settings.proxyHost)
        assertTrue(settings.showThumbnails)
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val proxyHostKey = context.getString(R.string.pref_key_proxy_host)
        assertEquals(state.proxyHost, preferences.getString(proxyHostKey, null))
    }

    private fun writeZip(
        file: File,
        entries: Map<String, String>,
    ) {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private suspend fun restoreBackupState(
        state: ConfigBackupState,
        context: Context,
    ) {
        val failures = mutableListOf<Exception>()
        try {
            state.restoreConfig()
        } catch (e: Exception) {
            failures.add(e)
        }
        try {
            state.restoreDatabase(context)
        } catch (e: Exception) {
            failures.add(e)
        }
        try {
            state.restorePreferences(context)
        } catch (e: Exception) {
            failures.add(e)
        }
        if (failures.isNotEmpty()) {
            throw AssertionError("Failed to restore test state").apply {
                failures.forEach { addSuppressed(it) }
            }
        }
    }

    private fun readZipEntries(file: File): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(file.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }
}
