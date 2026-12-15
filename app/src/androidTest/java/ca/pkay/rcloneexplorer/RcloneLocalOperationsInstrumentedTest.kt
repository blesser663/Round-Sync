package ca.pkay.rcloneexplorer

import android.os.Bundle
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RcloneLocalOperationsInstrumentedTest {
    @Test(timeout = 60000)
    fun localBackendDirectoryLifecycle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rclone = Rclone(context)
        val local = RemoteItem(":local", "unknown")
        val root = File.createTempFile("rclone-local-ops-", "", context.cacheDir)
        assertTrue(root.delete())
        assertTrue(root.mkdir())
        val source = File(root, "source.txt")
        source.writeText("Round Sync local backend")
        val createdDir = File(root, "created")
        val uploadedDir = File(root, "uploaded")
        val moved = File(root, "moved.txt")
        try {
            assertTrue(rclone.makeDirectory(local, createdDir.absolutePath))
            assertTrue(createdDir.isDirectory)

            val listing = rclone.getDirectoryContent(local, root.absolutePath, false)
            assertNotNull(listing)
            val names = listing!!.map { it.name }.toSet()
            assertTrue(names.contains("source.txt"))
            assertTrue(names.contains("created"))
            assertFalse(listing.first { it.name == "source.txt" }.isDir)
            assertTrue(listing.first { it.name == "created" }.isDir)

            assertTrue(rclone.makeDirectory(local, uploadedDir.absolutePath))
            awaitRcloneProcess(
                rclone.uploadFile(local, uploadedDir.absolutePath, source.absolutePath),
                "upload to local backend",
            )
            val uploaded = File(uploadedDir, "source.txt")
            assertTrue("upload did not create ${uploaded.absolutePath}", uploaded.isFile)
            assertEquals("Round Sync local backend", uploaded.readText())

            assertTrue(rclone.moveTo(local, source.absolutePath, moved.absolutePath))
            assertFalse(source.exists())
            assertTrue(moved.isFile)
            assertEquals("Round Sync local backend", moved.readText())

            val afterMove = rclone.getDirectoryContent(local, root.absolutePath, false)
            assertNotNull(afterMove)
            val movedItem = afterMove!!.firstOrNull { it.name == "moved.txt" }
            assertNotNull(movedItem)
            awaitRcloneProcess(rclone.deleteItems(local, movedItem!!), "delete local item")
            assertFalse(moved.exists())
            val afterDelete = rclone.getDirectoryContent(local, root.absolutePath, false)
            assertNotNull(afterDelete)
            assertFalse(afterDelete!!.any { it.name == "moved.txt" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test(timeout = 60000)
    fun nativeVersionInvocationRecordsTiming() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rclone = Rclone(context)
        val versions = mutableListOf<String>()
        val durations = mutableListOf<Long>()
        repeat(3) {
            val start = System.nanoTime()
            val version = rclone.getRcloneVersion()
            durations.add(System.nanoTime() - start)
            versions.add(version)
        }
        assertTrue(
            "unexpected rclone versions: $versions",
            versions.all { it != "-1" && Regex("\\d+\\.\\d+").containsMatchIn(it) },
        )
        val averageMs = durations.sum() / durations.size / 1_000_000L
        Log.i("RcloneTiming", "rclone --version avg=${averageMs}ms samples=$durations")
        val status =
            Bundle().apply {
                putString("rclone_version", versions.first())
                putLong("rclone_version_avg_ms", averageMs)
                putLongArray("rclone_version_samples_ns", durations.toLongArray())
            }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, status)
    }
}
