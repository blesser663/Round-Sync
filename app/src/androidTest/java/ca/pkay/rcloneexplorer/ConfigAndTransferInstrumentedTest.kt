package ca.pkay.rcloneexplorer

import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConfigAndTransferInstrumentedTest {
    @Test(timeout = 120000)
    fun configuredAliasCrudAndTransferRoundTrip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rclone = Rclone(context)
        val suffix = System.nanoTime()
        val remoteName = "e2e-alias-$suffix"
        val root = File(context.cacheDir, "e2e-alias-$suffix").apply { mkdirs() }
        val configFile = File(context.filesDir, "rclone.conf")
        val snapshot = configFile.takeIf { it.exists() }?.readBytes()
        try {
            val targetA = File(root, "target-a").apply { mkdirs() }
            val targetB = File(root, "target-b").apply { mkdirs() }
            awaitRcloneProcess(
                rclone.configCreate(mutableListOf(remoteName, "alias", "remote", targetA.absolutePath)),
                "create alias remote",
            )
            val created = rclone.getConfig(remoteName)
            assertNotNull(created)
            assertEquals("alias", created!!["type"])
            assertEquals(targetA.absolutePath, created["remote"])

            val alias = RemoteItem(remoteName, "alias")
            val localSource = File(root, "local-source").apply { mkdirs() }
            File(localSource, "keep.txt").writeText("keep payload")
            File(localSource, "skip.tmp").writeText("filtered payload")
            val filters = arrayListOf(FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp"))
            awaitRcloneProcess(
                rclone.sync(
                    alias,
                    localSource.absolutePath,
                    "//$remoteName",
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
                    true,
                    filters,
                    false,
                ),
                "copy local to alias",
            )
            val copied = File(targetA, "keep.txt")
            assertTrue(copied.isFile)
            assertEquals("keep payload", copied.readText())
            assertFalse(File(targetA, "skip.tmp").exists())

            awaitRcloneProcess(
                rclone.configUpdate(mutableListOf(remoteName, "remote", targetB.absolutePath)),
                "update alias remote",
            )
            val updated = rclone.getConfig(remoteName)
            assertNotNull(updated)
            assertEquals("alias", updated!!["type"])
            assertEquals(targetB.absolutePath, updated["remote"])

            awaitRcloneProcess(
                rclone.sync(
                    alias,
                    localSource.absolutePath,
                    "//$remoteName",
                    SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    false,
                    arrayListOf(),
                    false,
                ),
                "sync local to updated alias",
            )
            assertEquals("keep payload", File(targetB, "keep.txt").readText())
            assertTrue(File(targetB, "skip.tmp").isFile)

            val remoteOnly = File(targetB, "remote-only.txt").apply { writeText("stale") }
            awaitRcloneProcess(
                rclone.sync(
                    alias,
                    localSource.absolutePath,
                    "//$remoteName",
                    SyncDirectionObject.SYNC_LOCAL_TO_REMOTE,
                    false,
                    arrayListOf(),
                    false,
                ),
                "sync delete stale remote file",
            )
            assertFalse(remoteOnly.exists())

            val pulled = File(root, "pulled").apply { mkdirs() }
            awaitRcloneProcess(
                rclone.sync(
                    alias,
                    pulled.absolutePath,
                    "//$remoteName",
                    SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
                    false,
                    arrayListOf(),
                    false,
                ),
                "copy remote to local",
            )
            assertEquals("keep payload", File(pulled, "keep.txt").readText())
            assertEquals("filtered payload", File(pulled, "skip.tmp").readText())
        } finally {
            runBlocking { rclone.deleteRemote(remoteName) }
            root.deleteRecursively()
            restoreConfigFile(configFile, snapshot)
        }
        assertNull(rclone.getConfig(remoteName))
    }
}
