package ca.pkay.rcloneexplorer.items

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectoryObjectSnapshotTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(path: String) =
        FileItem(
            remote = remote,
            path = path,
            name = path.substringAfterLast('/'),
            size = 1,
            modTime = "2026-01-01T00:00:00Z",
            mimeType = "text/plain",
            isDir = false,
            startAtRoot = false,
        )

    @Test
    fun cachedSnapshotIsIsolatedFromInputAndVisibleListMutations() {
        val directory = DirectoryObject { 0L }
        val input = mutableListOf(file("a"), file("b"))
        directory.set("//drive", input)

        input.add(file("input-mutation"))
        directory.directoryContent.add(file("visible-mutation"))
        directory.restoreFromCache("//drive")

        assertEquals(listOf("a", "b"), directory.directoryContent.map { it.name })
        directory.directoryContent.removeAt(0)
        directory.restoreFromCache("//drive")
        assertEquals(listOf("a", "b"), directory.directoryContent.map { it.name })
    }

    @Test
    fun changingPathClearsVisibleContentWithoutDroppingParentSnapshots() {
        val directory = DirectoryObject { 0L }
        directory.set("//drive", listOf(file("root.txt")))
        directory.setPath("//drive/sub")

        assertEquals("//drive/sub", directory.currentPath)
        assertTrue(directory.directoryContent.isEmpty())
        assertTrue(directory.isPathInCache("//drive"))

        directory.setContent(listOf(file("child.txt")))
        directory.restoreFromCache("//drive")
        assertEquals("//drive", directory.currentPath)
        assertEquals(listOf("root.txt"), directory.directoryContent.map { it.name })
    }

    @Test
    fun cacheValidityIsPerPathAndExpiresAtFiveMinutes() {
        var now = 0L
        val directory = DirectoryObject { now }
        directory.set("//drive/root", listOf(file("root.txt")))
        now = 100L
        directory.set("//drive/child", listOf(file("child.txt")))
        now = 300_000L

        assertFalse(directory.isContentValid("//drive/root"))
        assertTrue(directory.isContentValid("//drive/child"))
        assertTrue(directory.isContentValid())
        assertTrue(directory.isContentValid("//drive/uncached"))

        directory.removePathFromCache("//drive/root")
        assertFalse(directory.isPathInCache("//drive/root"))
        assertTrue(directory.isContentValid("//drive/root"))
    }

    @Test
    fun clearResetsPathContentAndEveryCachedSnapshot() {
        val directory = DirectoryObject { 0L }
        directory.set("//drive", listOf(file("a")))
        directory.set("//drive/sub", listOf(file("b")))

        directory.clear()

        assertEquals("", directory.currentPath)
        assertTrue(directory.directoryContent.isEmpty())
        assertFalse(directory.isPathInCache("//drive"))
        assertFalse(directory.isPathInCache("//drive/sub"))
        assertTrue(directory.isContentValid("//drive"))
    }
}
