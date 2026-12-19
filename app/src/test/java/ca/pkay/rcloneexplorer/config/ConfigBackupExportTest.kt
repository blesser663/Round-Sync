package ca.pkay.rcloneexplorer.config

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Database.AppDatabase
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Database.json.DatabaseBackup
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneConfiguration
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class ConfigBackupExportTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val configFile: File get() = File(context.filesDir, "rclone.conf")
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        AppDatabase.clearInstanceForTest()
        context.deleteDatabase(AppDatabase.NAME)
        configFile.delete()
        prefs.edit().clear().commit()
    }

    @Test
    fun exportWritesUtf8ZipWithConfigDatabaseAndPreferences() =
        runBlocking(Dispatchers.IO) {
            configFile.writeText("[drive]\ntype = local\n# café\n")
            DatabaseHandler(context).use { db ->
                db.createTask(Task(0).apply { title = "Export task é" })
            }
            prefs
                .edit()
                .putBoolean(context.getString(R.string.pref_key_logs), true)
                .putString(context.getString(R.string.pref_key_proxy_host), "export.example")
                .putInt(context.getString(R.string.pref_key_proxy_port), 3128)
                .commit()
            val output = ByteArrayOutputStream()
            val uri = exportUri(output)

            ConfigBackupManager(context, Rclone(context)).export(uri)

            val entries = readZip(output.toByteArray())
            assertEquals(setOf("rcx.json", "rcx.prefs", "rclone.conf"), entries.keys)
            assertEquals(configFile.readText(), entries.getValue("rclone.conf"))
            val database = DatabaseBackup.decode(entries.getValue("rcx.json"))
            assertEquals("Export task é", database.tasks.single().title)
            val exportedPrefs = JSONObject(entries.getValue("rcx.prefs"))
            assertEquals(true, exportedPrefs.getBoolean("useLogs"))
            assertEquals("export.example", exportedPrefs.getString("proxyHost"))
            assertEquals(3128, exportedPrefs.getInt("proxyPort"))
        }

    @Test
    fun exportPropagatesMissingConfigFailure() {
        val output = ByteArrayOutputStream()
        val uri = exportUri(output)
        assertThrows(IOException::class.java) {
            runBlocking { ConfigBackupManager(context, Rclone(context)).export(uri) }
        }
        assertEquals(0, output.size())
    }

    @Test
    fun exportPropagatesOutputStreamWriteFailure() {
        configFile.writeText("[drive]\ntype = local\n")
        val failingStream =
            object : OutputStream() {
                override fun write(b: Int): Unit = throw IOException("write failed")
            }
        val uri = exportUri(failingStream)
        assertThrows(IOException::class.java) {
            runBlocking { ConfigBackupManager(context, Rclone(context)).export(uri) }
        }
    }

    @Test
    fun exportPropagatesOutputStreamCloseFailure() {
        configFile.writeText("[drive]\ntype = local\n")
        val failingStream =
            object : OutputStream() {
                override fun write(b: Int) = Unit

                override fun close(): Unit = throw IOException("close failed")
            }
        val uri = exportUri(failingStream)
        assertThrows(IOException::class.java) {
            runBlocking { ConfigBackupManager(context, Rclone(context)).export(uri) }
        }
    }

    @Test
    fun exportPropagatesDestinationOpenFailure() {
        configFile.writeText("[drive]\ntype = local\n")
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.export/${System.nanoTime()}.zip")
        shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            throw IOException("open failed")
        }
        val cacheBefore =
            context.cacheDir
                .listFiles()
                ?.map { it.name }
                ?.toSet()
                .orEmpty()

        assertThrows(IOException::class.java) {
            runBlocking { ConfigBackupManager(context, Rclone(context)).export(uri) }
        }
        val leakedStaging =
            context.cacheDir
                .listFiles()
                ?.map { it.name }
                ?.filter { it.startsWith("rclone-backup-") && it !in cacheBefore }
                .orEmpty()
        assertEquals(emptyList<String>(), leakedStaging)
    }

    @Test
    fun exportRunsOnInjectedDispatcherAndPreservesZipFormat() {
        configFile.writeText("[drive]\ntype = local\n# café\n")
        runBlocking(Dispatchers.IO) {
            DatabaseHandler(context).use { db ->
                db.createTask(Task(0).apply { title = "Dispatcher task" })
            }
        }
        val output = ByteArrayOutputStream()
        val destinationThread = AtomicReference<String>()
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.export/${System.nanoTime()}.zip")
        shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            destinationThread.set(Thread.currentThread().name)
            output
        }
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "config-export-io") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val rclone =
                Rclone(
                    context,
                    ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "exit 0").start() },
                    ioDispatcher = dispatcher,
                )
            val callerThread = Thread.currentThread().name

            runBlocking {
                ConfigBackupManager(context, rclone, ioDispatcher = dispatcher).export(uri)
            }

            assertTrue(destinationThread.get().startsWith("config-export-io"))
            assertNotEquals(callerThread, destinationThread.get())
            val entries = readZip(output.toByteArray())
            assertEquals(setOf("rcx.json", "rcx.prefs", "rclone.conf"), entries.keys)
            assertEquals(configFile.readText(), entries.getValue("rclone.conf"))
            val database = DatabaseBackup.decode(entries.getValue("rcx.json"))
            assertEquals("Dispatcher task", database.tasks.single().title)
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun exportCancellationClosesDestinationAndRemovesStaging() =
        runBlocking {
            configFile.writeText("[drive]\ntype = local\n")
            val writeStarted = CountDownLatch(1)
            val closeCalled = CountDownLatch(1)
            val blockingStream =
                object : OutputStream() {
                    override fun write(b: Int) {
                        writeStarted.countDown()
                        closeCalled.await(5, TimeUnit.SECONDS)
                    }

                    override fun write(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ) {
                        writeStarted.countDown()
                        closeCalled.await(5, TimeUnit.SECONDS)
                    }

                    override fun close() {
                        closeCalled.countDown()
                    }
                }
            val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.export/${System.nanoTime()}.zip")
            shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) { blockingStream }
            val configuration =
                RcloneConfiguration(
                    context,
                    RcloneProcessRunner(
                        context,
                        ProcessExecutor { _, _ -> ProcessBuilder("sh", "-c", "exit 0").start() },
                    ),
                )
            val before =
                context.cacheDir
                    .listFiles()
                    ?.map { it.name }
                    ?.toSet()
                    .orEmpty()
            val job =
                launch(Dispatchers.Default) {
                    runCatching { configuration.exportConfigFileCancellable(uri) }
                }
            try {
                assertTrue(writeStarted.await(5, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(closeCalled.await(2, TimeUnit.SECONDS))
                val leakedStaging =
                    context.cacheDir
                        .listFiles()
                        ?.map { it.name }
                        ?.filter { it.startsWith("rclone-backup-") && it !in before }
                        .orEmpty()
                assertEquals(emptyList<String>(), leakedStaging)
            } finally {
                closeCalled.countDown()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    private fun exportUri(output: OutputStream): Uri {
        val uri = Uri.parse("content://ca.pkay.rcloneexplorer.test.export/${System.nanoTime()}.zip")
        shadowOf(context.contentResolver).registerOutputStream(uri, output)
        return uri
    }

    private fun readZip(bytes: ByteArray): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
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
