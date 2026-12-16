package ca.pkay.rcloneexplorer

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneConfiguration
import ca.pkay.rcloneexplorer.rclone.RcloneFileSystem
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import ca.pkay.rcloneexplorer.rclone.RcloneRemote
import ca.pkay.rcloneexplorer.rclone.SyncOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class RcloneCollaboratorsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val binary: String
        get() = context.applicationInfo.nativeLibraryDir + "/librclone.so"

    private val configFile: String
        get() = context.filesDir.path + "/rclone.conf"

    private val cacheDir: String
        get() = context.cacheDir.absolutePath

    private val syncFlags =
        listOf(
            "--transfers",
            "1",
            "--stats=1s",
            "--stats-log-level",
            "NOTICE",
            "--use-json-log",
        )

    @Before
    fun clearPreferences() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .clear()
            .commit()
    }

    private fun plainCommand(
        args: List<String>,
        logging: Boolean = false,
    ): List<String> =
        buildList {
            add(binary)
            add("--config")
            add(configFile)
            if (logging) add("-vvv")
            addAll(args)
        }

    private fun optionsCommand(
        args: List<String>,
        logging: Boolean = false,
    ): List<String> =
        buildList {
            add(binary)
            add("--cache-chunk-path")
            add(cacheDir)
            add("--cache-db-path")
            add(cacheDir)
            add("--config")
            add(configFile)
            if (logging) add("-vvv")
            addAll(args)
        }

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
        assertEquals(
            plainCommand(listOf("lsjson", "remote:/"), logging = true),
            command.toList(),
        )
        assertEquals(
            optionsCommand(listOf("lsjson", "remote:/"), logging = true),
            runner.createCommandWithOptions("lsjson", "remote:/").toList(),
        )
        val env = runner.getRcloneEnv("TMPDIR=/custom")
        assertEquals(
            listOf(
                "http_proxy=https://user:secret@proxy.example:3128",
                "https_proxy=https://user:secret@proxy.example:3128",
                "no_proxy=localhost",
                "TMPDIR=/custom",
            ),
            env.toList(),
        )
        assertEquals(4, env.size)
        assertEquals(1, env.count { it.startsWith("http_proxy=") })
        assertEquals(1, env.count { it.startsWith("https_proxy=") })
        assertEquals(1, env.count { it.startsWith("no_proxy=") })
        assertEquals(1, env.count { it.startsWith("TMPDIR=") })
        assertEquals(0, env.count { it.startsWith("RCLONE_LOCAL_NO_SET_MODTIME=") })
    }

    @Test
    fun proxyEnvironmentUsesExactDefaultsAndEmptyAuthentication() {
        val runner = RcloneProcessRunner(context)
        assertEquals(
            listOf("TMPDIR=$cacheDir"),
            runner.getRcloneEnv().toList(),
        )

        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_use_proxy), true)
            .putString(context.getString(R.string.pref_key_proxy_protocol), "http")
            .putString(context.getString(R.string.pref_key_proxy_host), "proxy.example")
            .putInt(context.getString(R.string.pref_key_proxy_port), 8080)
            .putString(context.getString(R.string.pref_key_proxy_username), "")
            .putString(context.getString(R.string.pref_key_proxy_password), "")
            .putString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            .commit()

        assertEquals(
            listOf(
                "http_proxy=http://proxy.example:8080",
                "https_proxy=http://proxy.example:8080",
                "no_proxy=localhost",
                "TMPDIR=$cacheDir",
            ),
            runner.getRcloneEnv().toList(),
        )
    }

    @Test
    @Config(sdk = [23])
    fun legacyAndroidEnvironmentDisablesLocalModTimes() {
        val runner = RcloneProcessRunner(context)
        assertEquals(
            listOf(
                "TMPDIR=$cacheDir",
                "RCLONE_LOCAL_NO_SET_MODTIME=true",
            ),
            runner.getRcloneEnv().toList(),
        )
        assertEquals(
            "RCLONE_LOCAL_NO_SET_MODTIME=false",
            runner
                .getRcloneEnv("RCLONE_LOCAL_NO_SET_MODTIME=false")
                .single { it.startsWith("RCLONE_LOCAL_NO_SET_MODTIME=") },
        )
    }

    @Test
    fun environmentOverwriteReplacesMatchingValuesExactlyOnce() {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(R.string.pref_key_use_proxy), true)
            .putString(context.getString(R.string.pref_key_proxy_protocol), "https")
            .putString(context.getString(R.string.pref_key_proxy_host), "proxy.example")
            .putInt(context.getString(R.string.pref_key_proxy_port), 3128)
            .putString(context.getString(R.string.pref_key_proxy_username), "user")
            .putString(context.getString(R.string.pref_key_proxy_password), "secret")
            .putString(context.getString(R.string.pref_key_no_proxy_hosts), "localhost")
            .commit()
        val runner = RcloneProcessRunner(context)

        val env =
            runner.getRcloneEnv(
                "http_proxy=http://override:1234",
                "https_proxy=https://secure:443",
                "no_proxy=example.com",
                "TMPDIR=/custom-tmp",
                "TMPDIR=/final-tmp",
            )

        assertEquals(
            listOf(
                "http_proxy=http://override:1234",
                "https_proxy=https://secure:443",
                "no_proxy=example.com",
                "TMPDIR=/final-tmp",
            ),
            env.toList(),
        )
        assertEquals(4, env.size)
        assertEquals(1, env.count { it.startsWith("http_proxy=") })
        assertEquals(1, env.count { it.startsWith("https_proxy=") })
        assertEquals(1, env.count { it.startsWith("no_proxy=") })
        assertEquals(1, env.count { it.startsWith("TMPDIR=") })
        assertEquals(0, env.count { it.startsWith("RCLONE_LOCAL_NO_SET_MODTIME=") })
    }

    @Test
    fun configurationParsesSelectedRemoteAndBuildsExactConfigCommands() {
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
        assertEquals(
            plainCommand(listOf("config", "dump")),
            captured.get().first.toList(),
        )

        val createOptions = mutableListOf("drive", "drive", "scope", "drive")
        val createProcess = configuration.configCreate(createOptions)
        assertNotNull(createProcess)
        assertEquals(listOf("drive", "drive", "scope", "drive", "--obscure"), createOptions)
        assertEquals(
            plainCommand(listOf("config", "create", "drive", "drive", "scope", "drive", "--obscure")),
            captured.get().first.toList(),
        )

        val updateOptions = mutableListOf("drive", "scope", "drive")
        val updateProcess = configuration.configUpdate(updateOptions)
        assertNotNull(updateProcess)
        assertEquals(listOf("drive", "scope", "drive"), updateOptions)
        assertEquals(
            plainCommand(listOf("config", "update", "drive", "scope", "drive")),
            captured.get().first.toList(),
        )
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
        assertEquals(
            plainCommand(listOf("config", "dump")),
            captured.get().first.toList(),
        )
    }

    @Test
    fun syncLocalToRemoteBuildsExactCommandWithChecksumFiltersAndDeleteExcluded() {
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
                SyncOptions(true, filters, true),
            )
        assertNotNull(process)
        assertEquals(
            optionsCommand(
                listOf("sync", "/local", "drive:folder") +
                    syncFlags +
                    listOf(
                        "--checksum",
                        "--delete-excluded",
                        "--filter",
                        "+ *.jpg",
                        "--filter",
                        "- *.tmp",
                    ),
            ),
            captured.get().first.toList(),
        )
        assertEquals(
            listOf("TMPDIR=$cacheDir"),
            captured.get().second.toList(),
        )
    }

    @Test
    fun syncRemoteToLocalReversesOperandsAndOmitsDisabledFlags() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(captured),
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val remote = RemoteItem("drive", "drive")
        val filters = arrayListOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.bak"))
        val process =
            fileSystem.sync(
                remote,
                "/local",
                "folder",
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
                SyncOptions(false, filters, false),
            )
        assertNotNull(process)
        assertEquals(
            optionsCommand(
                listOf("sync", "drive:folder", "/local") +
                    syncFlags +
                    listOf("--filter", "- *.bak"),
            ),
            captured.get().first.toList(),
        )
    }

    @Test
    fun copyDirectionsKeepOperandOrderForLocalAndRemoteSources() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(captured),
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val remote = RemoteItem("drive", "drive")

        val localToRemote =
            fileSystem.sync(
                remote,
                "/local",
                "folder",
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                SyncOptions(false, arrayListOf(), false),
            )
        assertNotNull(localToRemote)
        assertEquals(
            optionsCommand(listOf("copy", "/local", "drive:folder") + syncFlags),
            captured.get().first.toList(),
        )

        val remoteToLocal =
            fileSystem.sync(
                remote,
                "/local",
                "folder",
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                SyncOptions(false, arrayListOf(), false),
            )
        assertNotNull(remoteToLocal)
        assertEquals(
            optionsCommand(listOf("copy", "drive:folder", "/local") + syncFlags),
            captured.get().first.toList(),
        )
    }

    @Test
    fun unknownSyncDirectionReturnsNullWithoutSpawning() {
        val spawns = AtomicInteger()
        val runner =
            RcloneProcessRunner(
                context,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    outputProcess("")
                },
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val process =
            fileSystem.sync(
                RemoteItem("drive", "drive"),
                "/local",
                "folder",
                99,
                SyncOptions(false, arrayListOf(), false),
            )
        assertNull(process)
        assertEquals(0, spawns.get())
    }

    @Test
    fun moveToBuildsExactSourceAndDestinationPaths() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner =
            RcloneProcessRunner(
                context,
                recordingExecutor(captured),
            )
        val fileSystem = RcloneFileSystem(context, runner)
        val remote = RemoteItem("drive", "drive")
        val item =
            FileItem(
                remote,
                "docs/report.txt",
                "report.txt",
                10,
                "2026-06-01T00:00:00Z",
                "text/plain",
                false,
                false,
            )

        val moved = fileSystem.moveTo(remote, item, "archive")
        assertNotNull(moved)
        assertEquals(
            optionsCommand(listOf("moveto", "drive:docs/report.txt", "drive:archive/report.txt")),
            captured.get().first.toList(),
        )

        val movedToRoot = fileSystem.moveTo(remote, item, "//drive")
        assertNotNull(movedToRoot)
        assertEquals(
            optionsCommand(listOf("moveto", "drive:docs/report.txt", "drive:report.txt")),
            captured.get().first.toList(),
        )

        assertTrue(fileSystem.moveTo(remote, "docs/report.txt", "archive/report.txt"))
        assertEquals(
            optionsCommand(listOf("moveto", "drive:docs/report.txt", "drive:archive/report.txt")),
            captured.get().first.toList(),
        )
    }

    @Test
    fun rootModeAbsolutePathsForListingMkdirUploadServeAndMove() {
        val captured = AtomicReference<Pair<Array<String>, Array<String>>>()
        val runner = RcloneProcessRunner(context, recordingExecutor(captured, "[]"))
        val fileSystem = RcloneFileSystem(context, runner)
        val remote = RemoteItem("drive", "sftp")

        fileSystem.getDirectoryContent(remote, "/folder", true)
        assertEquals("drive:/folder", captured.get().first.last())
        fileSystem.getDirectoryContent(remote, "/drive", true)
        assertEquals("drive:/drive", captured.get().first.last())

        assertTrue(fileSystem.makeDirectory(remote, "//drive"))
        assertEquals("drive:/", captured.get().first.last())
        assertTrue(fileSystem.makeDirectory(remote, ""))
        assertEquals("drive:/", captured.get().first.last())
        assertTrue(fileSystem.makeDirectory(remote, "/new"))
        assertEquals("drive:/new", captured.get().first.last())

        val item =
            FileItem(
                remote,
                "/docs/report.txt",
                "report.txt",
                10,
                "2026-06-01T00:00:00Z",
                "text/plain",
                false,
                false,
            )
        assertNotNull(fileSystem.moveTo(remote, item, "/"))
        assertTrue(captured.get().first.contains("drive:/docs/report.txt"))
        assertTrue(captured.get().first.contains("drive:/report.txt"))

        val uploadDir = File(context.cacheDir, "upload-dir").apply { mkdirs() }
        try {
            assertNotNull(fileSystem.uploadFile(remote, "/", uploadDir.absolutePath))
            assertTrue(captured.get().first.contains("drive:/upload-dir"))
        } finally {
            uploadDir.deleteRecursively()
        }

        assertNotNull(
            fileSystem.serve(
                ca.pkay.rcloneexplorer.rclone.ServeConfig(2, 8080, false, null, null),
                remote,
                "/",
                null,
            ),
        )
        assertTrue(captured.get().first.contains("drive:/"))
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
