package ca.pkay.rcloneexplorer

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.config.ConfigBackupManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

class ConfigBackupInstrumentedTest {
    @Test(timeout = 120000)
    fun exportAndImportRoundTripThroughFileProvider() =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val rclone = Rclone(context)
            val configFile = File(context.filesDir, "rclone.conf")
            val snapshot = configFile.takeIf { it.exists() }?.readBytes()
            val reportDir = File(context.cacheDir, "report").apply { mkdirs() }
            val suffix = System.nanoTime()
            val exported = File(reportDir, "e2e-backup-$suffix.zip")
            val invalid = File(reportDir, "e2e-invalid-$suffix.zip")
            try {
                val seeded = "[e2e-backup-$suffix]\ntype = alias\nremote = /storage/emulated/0/Download\n"
                configFile.writeText(seeded)
                val authority = "${context.packageName}.fileprovider"
                val exportUri = FileProvider.getUriForFile(context, authority, exported)
                val manager = ConfigBackupManager(context, rclone)

                manager.export(exportUri)

                assertTrue(exported.isFile)
                val entries = readZipEntries(exported)
                assertEquals(setOf("rcx.json", "rcx.prefs", "rclone.conf"), entries.keys)
                assertEquals(seeded, entries.getValue("rclone.conf"))
                assertTrue(entries.getValue("rcx.json").contains("\"tasks\""))
                assertTrue(entries.getValue("rcx.prefs").contains("isDarkTheme"))

                configFile.writeText("[temporary]\ntype = alias\nremote = /\n")
                val importResult = manager.import(exportUri)
                assertEquals(ConfigBackupManager.ImportResult.Success, importResult)
                assertEquals(seeded, configFile.readText())

                invalid.writeText("not a zip archive")
                val invalidUri = FileProvider.getUriForFile(context, authority, invalid)
                val invalidResult = manager.import(invalidUri)
                assertTrue(invalidResult is ConfigBackupManager.ImportResult.Failure)
                assertEquals(seeded, configFile.readText())
            } finally {
                exported.delete()
                invalid.delete()
                reportDir.delete()
                File(context.filesDir, "rclone.conf-tmp").delete()
                restoreConfigFile(configFile, snapshot)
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
