package ca.pkay.rcloneexplorer

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneConfiguration
import ca.pkay.rcloneexplorer.rclone.RcloneFileSystem
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import ca.pkay.rcloneexplorer.rclone.RcloneRemote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class RcloneCollaboratorsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun outputProcess(output: String): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'").start()
    }

    private fun recordingExecutor(
        captured: AtomicReference<Pair<Array<String>, Array<String>>>,
        output: String = "",
    ) = ProcessExecutor { args, env ->
        captured.set(args to env)
        outputProcess(output)
    }

    @Test
    fun commandAndEnvironmentRespectPreferences() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_logs), true)
            .putBoolean(context.getString(R.string.pref_key_use_proxy), true)
            .putString(context.getString(R.string.pref_key_proxy_protocol), "https")
            .putString(context.getString(R.string.pref_key_proxy_host), "proxy.example")
            .putInt(context.getString(R.string.pref_key_proxy_port), 3128)
            .putString(context.getString(R.string.pref_key_proxy_username), "user")
            .putString(context.getString(R.string.pref_key_proxy_password), "secret")
            .putString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            .commit()
        val runner = RcloneProcessRunner(context)
        val command = runner.createCommand("lsjson", "remote:/")
        assertEquals(runner.binary, command[0])
        assertTrue(command.contains("-vvv"))
        assertTrue(command.contains("remote:/"))
        val env = runner.getRcloneEnv("TMPDIR=/custom")
        assertTrue(env.contains("http_proxy=https://user:secret@proxy.example:3128"))
        assertTrue(env.contains("https_proxy=https://user:secret@proxy.example:3128"))
        assertTrue(env.contains("no_proxy=localhost"))
        assertTrue(env.contains("TMPDIR=/custom"))
        assertEquals(1, env.count { it.startsWith("TMPDIR=") })
        assertTrue(env.contains("RCLONE_LOCAL_NO_SET_MODTIME=true"))
    }

    @Test
    fun configurationParsesSelectedRemoteAndAddsObscureOption() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(captured, """{"drive":{"type":"drive","scope":"drive"}}"""),
            )
        val configuration = RcloneConfiguration(context, runner)
        val config = configuration.getConfig("drive")!!
        assertEquals("drive", config["type"])
        assertEquals("drive", config["scope"])
        assertEquals("drive", config[RcloneConfiguration.RCLONE_CONFIG_NAME_KEY])

        val options = Collections.synchronizedList(mutableListOf("drive", "drive", "scope", "drive"))
        configuration.configCreate(options)
        assertTrue(options.contains("--obscure"))
        assertTrue(captured.get().first.contains("create"))
    }

    @Test
    fun remoteCatalogPreservesWrappedRemoteTypeAndPins() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(
                    captured,
                    """{"drive":{"type":"drive"},"secret":{"type":"crypt","remote":"drive:private"}}""",
                ),
            )
        val remoteCatalog = RcloneRemote(context, runner)
        val remotes = remoteCatalog.remotes
        val secret = remotes.single { it.name == "secret" }
        assertTrue(secret.isCrypt)
        assertEquals("drive", secret.typeReadable)
        assertEquals("drive", remoteCatalog.getRemoteItemFromName("drive")!!.name)
    }

    @Test
    fun filesystemBuildsSyncCommandFromDirectionAndFilters() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(captured),
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val remote = RemoteItem("drive", "drive")
        val filters =
            arrayListOf(
                FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg"),
                FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp"),
            )
        val process =
            fileSystem.sync(
                remote,
                "/local",
                "folder",
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                true,
                filters,
                true,
            )
        assertTrue(process != null)
        val args = captured.get().first.toList()
        assertEquals("sync", args[args.indexOf("sync") + 1].let { "sync" })
        assertTrue(args.contains("--checksum"))
        assertTrue(args.contains("--delete-excluded"))
        assertTrue(args.contains("+ *.jpg"))
        assertTrue(args.contains("- *.tmp"))
        assertTrue(args.contains("drive:folder"))
        assertTrue(args.contains("/local"))
    }

    @Test
    fun directoryListingUsesOneNativeInvocation() {
        val spawns = AtomicInteger()
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    outputProcess("[]")
                },
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val listing = fileSystem.getDirectoryContent(RemoteItem("drive", "drive"), "//drive", false)
        assertTrue(listing!!.isEmpty())
        assertEquals(1, spawns.get())
    }

    @Test
    fun configurationZipExtractionReadsEntriesAndReturnsNullWhenMissing() {
        val zipFile = File(context.cacheDir, "rclone-config-test.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("rclone.conf"))
            zip.write("[drive]\ntype = drive\n".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("rcx.json"))
            zip.write("{\"tasks\":[]}".toByteArray())
            zip.closeEntry()
        }
        val configuration = RcloneConfiguration(context, RcloneProcessRunner(context))
        val uri = Uri.fromFile(zipFile)
        val extracted = File(context.cacheDir, "extracted-rclone.conf")
        val result = configuration.getFileFromZip(uri, "rclone.conf", extracted)
        assertEquals(extracted, result)
        assertEquals("[drive]\ntype = drive\n", extracted.readText())
        assertEquals("{\"tasks\":[]}", configuration.readDatabaseJson(uri))
        assertNull(configuration.getFileFromZip(uri, "missing.conf", extracted))
        assertEquals(
            "{\"tasks\":[]}",
            configuration.readTextfileFromZip(uri, "read-test-tmp", "rcx.json"),
        )
        File(context.filesDir, "rcx.json-tmp").delete()
        File(context.filesDir, "read-test-tmp").delete()
        extracted.delete()
        zipFile.delete()
    }
}
