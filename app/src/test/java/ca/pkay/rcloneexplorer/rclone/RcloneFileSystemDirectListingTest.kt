package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.process.ProcessRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class RcloneFileSystemDirectListingTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private lateinit var root: File

    @Before
    fun createRoot() {
        root = File(context.filesDir, "direct-listing-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun deleteRoot() {
        root.deleteRecursively()
    }

    private fun outputProcess(output: String): Process {
        val escaped = output.replace("'", "'\\''")
        return ProcessBuilder("sh", "-c", "printf '%s' '$escaped'").start()
    }

    private fun aliasRemote(): RemoteItem =
        RemoteItem("local", "alias").apply {
            setIsAlias(true)
            setIsPathAlias(true)
        }

    private fun writeConfig(content: String): String {
        val file = File(context.filesDir, "rclone.conf")
        file.writeText(content)
        return file.path
    }

    private fun writeAliasConfig(
        target: File = root,
        remoteName: String = "local",
    ): String =
        writeConfig(
            "[$remoteName]\n" +
                "type = alias\n" +
                "remote = ${target.absolutePath}\n",
        )

    private fun fileSystem(
        spawns: AtomicInteger,
        output: String = "[]",
    ): RcloneFileSystem {
        val executor =
            ProcessExecutor { _, _ ->
                spawns.incrementAndGet()
                outputProcess(output)
            }
        return RcloneFileSystem(context, RcloneProcessRunner(context, executor))
    }

    @Test
    fun pathAliasListingReadsLocalDirectoryWithoutSpawning() {
        File(root, "note.txt").writeText("hello")
        File(root, "image.png").writeBytes(byteArrayOf(1, 2, 3))
        File(root, "folder").mkdirs()
        File(root, "UPPER.TXT").writeText("upper")
        File(root, ".hidden").writeText("hidden")
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        val outcome =
            fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertFalse(outcome.storageUnavailable)
        val items = outcome.items
        assertNotNull(items)
        assertEquals(0, spawns.get())
        val byName = items!!.associateBy(FileItem::name)
        assertEquals(
            setOf(".hidden", "folder", "image.png", "note.txt", "UPPER.TXT"),
            byName.keys,
        )
        val note = byName.getValue("note.txt")
        assertEquals("note.txt", note.path)
        assertEquals(5L, note.size)
        assertEquals("text/plain; charset=utf-8", note.mimeType)
        assertFalse(note.isDir)
        assertTrue(note.modTime > 0)
        assertEquals("image/png", byName.getValue("image.png").mimeType)
        val folder = byName.getValue("folder")
        assertTrue(folder.isDir)
        assertEquals("inode/directory", folder.mimeType)
        assertEquals("UPPER.TXT", byName.getValue("UPPER.TXT").name)
        assertEquals(items.map(FileItem::name).sorted(), items.map(FileItem::name))
    }

    @Test
    fun pathAliasSubdirectoryListingPreservesExplorerPaths() {
        val sub = File(root, "sub").apply { mkdirs() }
        File(sub, "child.txt").writeText("child")
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        val relative =
            fileSystem.listDirectoryOutcome(aliasRemote(), "sub", false, ProcessRequest())
        val rootMode =
            fileSystem.listDirectoryOutcome(aliasRemote(), "/sub", true, ProcessRequest())

        assertEquals(0, spawns.get())
        assertEquals(listOf("child.txt"), relative.items?.map(FileItem::name))
        assertEquals("sub/child.txt", relative.items?.single()?.path)
        assertFalse(relative.items?.single()?.rootMode == true)
        assertEquals(listOf("child.txt"), rootMode.items?.map(FileItem::name))
        assertEquals("/sub/child.txt", rootMode.items?.single()?.path)
        assertTrue(rootMode.items?.single()?.rootMode == true)
    }

    @Test
    fun emptyDirectoryListsDirectlyWithoutSpawning() {
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        val outcome =
            fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertFalse(outcome.storageUnavailable)
        assertEquals(emptyList<FileItem>(), outcome.items)
        assertEquals(0, spawns.get())
    }

    @Test
    fun symlinkEntryFallsBackToRclone() {
        File(root, "target.txt").writeText("target")
        Files.createSymbolicLink(File(root, "link.txt").toPath(), File(root, "target.txt").toPath())
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        val outcome =
            fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertEquals(1, spawns.get())
        assertTrue(outcome.items.isNullOrEmpty())
    }

    @Test
    fun unknownExtensionFallsBackToRclone() {
        File(root, "mystery.unknownext").writeText("mystery")
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertEquals(1, spawns.get())
    }

    @Test
    fun aliasTargetingAnotherRemoteFallsBackToRclone() {
        val config =
            writeConfig(
                "[local]\n" +
                    "type = alias\n" +
                    "remote = drive:/somewhere\n",
            )
        assertTrue(config.isNotEmpty())
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertEquals(1, spawns.get())
    }

    @Test
    fun missingAliasDirectoryFallsBackToRclone() {
        writeAliasConfig(File(root, "missing"))
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertEquals(1, spawns.get())
    }

    @Test
    fun traversalPathFallsBackToRclone() {
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        fileSystem.listDirectoryOutcome(aliasRemote(), "../outside", false, ProcessRequest())

        assertEquals(1, spawns.get())
    }

    @Test
    fun cancelledDirectListingReturnsNoItemsWithoutSpawning() {
        File(root, "note.txt").writeText("hello")
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)
        val request = ProcessRequest().apply { cancel() }

        val outcome =
            fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, request)

        assertNull(outcome.items)
        assertFalse(outcome.storageUnavailable)
        assertEquals(0, spawns.get())
    }

    @Test
    fun symlinkAliasRootFallsBackToRclone() {
        val link = File(context.filesDir, "alias-root-link-${System.nanoTime()}")
        Files.createSymbolicLink(link.toPath(), root.toPath())
        try {
            writeAliasConfig(link)
            val spawns = AtomicInteger()
            val fileSystem = fileSystem(spawns)

            fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

            assertEquals(1, spawns.get())
        } finally {
            link.delete()
        }
    }

    @Test
    fun octetStreamAndExtensionlessEntriesMatchRcloneMetadata() {
        File(root, "archive.7z").writeBytes(byteArrayOf(1, 2, 3))
        File(root, ".nomedia").writeText("")
        File(root, "noext").writeText("x")
        File(root, "data.json").writeText("{}")
        writeAliasConfig()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        val items =
            fileSystem
                .listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())
                .items!!
                .associateBy(FileItem::name)

        assertEquals(0, spawns.get())
        assertEquals("application/octet-stream", items.getValue("archive.7z").mimeType)
        assertEquals("application/octet-stream", items.getValue(".nomedia").mimeType)
        assertEquals("application/octet-stream", items.getValue("noext").mimeType)
        assertEquals("application/json", items.getValue("data.json").mimeType)
    }

    @Test
    fun missingAliasConfigFallsBackToRclone() {
        File(context.filesDir, "rclone.conf").delete()
        val spawns = AtomicInteger()
        val fileSystem = fileSystem(spawns)

        fileSystem.listDirectoryOutcome(aliasRemote(), "//local", false, ProcessRequest())

        assertEquals(1, spawns.get())
    }
}
