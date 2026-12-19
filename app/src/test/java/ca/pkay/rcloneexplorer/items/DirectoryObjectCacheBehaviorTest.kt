package ca.pkay.rcloneexplorer.items

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectoryObjectCacheBehaviorTest {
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
    fun lruEvictionDropsLeastRecentlyRestoredPath() {
        var now = 0L
        val directory = DirectoryObject(maxEntries = 2) { now }
        directory.set("a", listOf(file("a.txt")))
        now = 1
        directory.set("b", listOf(file("b.txt")))
        now = 2
        directory.restoreFromCache("a")
        now = 3

        directory.set("c", listOf(file("c.txt")))

        assertTrue(directory.isPathInCache("a"))
        assertFalse(directory.isPathInCache("b"))
        assertTrue(directory.isPathInCache("c"))
        directory.restoreFromCache("a")
        assertEquals(listOf("a.txt"), directory.directoryContent.map { it.name })
    }

    @Test
    fun repeatedSetOfSamePathRefreshesValueAndRecencyWithoutGrowingCache() {
        var now = 0L
        val directory = DirectoryObject(maxEntries = 2) { now }
        directory.set("a", listOf(file("a-old.txt")))
        now = 10
        directory.set("b", listOf(file("b.txt")))
        now = 20
        directory.set("a", listOf(file("a-new.txt")))
        now = 30

        directory.set("c", listOf(file("c.txt")))

        assertTrue(directory.isPathInCache("a"))
        assertFalse(directory.isPathInCache("b"))
        assertTrue(directory.isPathInCache("c"))
        directory.restoreFromCache("a")
        assertEquals(listOf("a-new.txt"), directory.directoryContent.map { it.name })
    }

    @Test
    fun writingContentPrunesExpiredEntriesEvenBelowCapacity() {
        var now = 0L
        val directory = DirectoryObject(maxEntries = 4) { now }
        directory.set("old", listOf(file("old.txt")))
        now = 100_000L
        directory.set("kept", listOf(file("kept.txt")))
        now = 300_000L

        directory.set("new", listOf(file("new.txt")))

        assertFalse(directory.isPathInCache("old"))
        assertTrue(directory.isPathInCache("kept"))
        assertTrue(directory.isPathInCache("new"))
    }

    @Test
    fun expiredEntryRemainsRestorableUntilAnotherWritePrunesIt() {
        var now = 0L
        val directory = DirectoryObject { now }
        directory.set("old", listOf(file("old.txt")))
        now = 300_000L

        assertTrue(directory.isPathInCache("old"))
        assertFalse(directory.isContentValid("old"))
        directory.restoreFromCache("old")
        assertEquals(listOf("old.txt"), directory.directoryContent.map { it.name })
        assertTrue(directory.isPathInCache("old"))

        directory.set("new", listOf(file("new.txt")))

        assertFalse(directory.isPathInCache("old"))
        assertTrue(directory.isContentValid("old"))
    }

    @Test
    fun recachingVisibleListStillIsolatesCachedSnapshot() {
        val directory = DirectoryObject { 0L }
        directory.set("//drive", listOf(file("a")))
        val visible = directory.directoryContent
        visible.add(file("b"))
        directory.setContent(visible)
        visible.clear()

        directory.restoreFromCache("//drive")
        assertEquals(listOf("a", "b"), directory.directoryContent.map { it.name })
        directory.directoryContent.removeAt(0)
        directory.restoreFromCache("//drive")
        assertEquals(listOf("a", "b"), directory.directoryContent.map { it.name })
    }

    @Test
    fun replacingContentWithoutTimestampRefreshPreservesExpiryAndSnapshot() {
        var now = 0L
        val directory = DirectoryObject { now }
        directory.set("//drive", listOf(file("old")))
        now = 10 * 60 * 1000L

        directory.setContent(listOf(file("new")), refreshTimestamp = false)

        assertTrue(directory.isPathInCache("//drive"))
        assertFalse(directory.isContentValid("//drive"))
        assertEquals(listOf("new"), directory.directoryContent.map { it.name })
        directory.restoreFromCache("//drive")
        assertEquals(listOf("new"), directory.directoryContent.map { it.name })

        val visible = directory.directoryContent
        visible.add(file("extra"))
        directory.setContent(visible, refreshTimestamp = false)
        visible.clear()
        directory.restoreFromCache("//drive")
        assertEquals(listOf("new", "extra"), directory.directoryContent.map { it.name })
        assertFalse(directory.isContentValid("//drive"))
    }

    @Test
    fun nullAndEmptyPathsAreCachedIndependently() {
        val directory = DirectoryObject { 0L }
        directory.set(null, listOf(file("null.txt")))
        directory.set("", listOf(file("empty.txt")))

        assertTrue(directory.isPathInCache(null))
        assertTrue(directory.isPathInCache(""))
        directory.restoreFromCache(null)
        assertNull(directory.currentPath)
        assertEquals(listOf("null.txt"), directory.directoryContent.map { it.name })
        directory.restoreFromCache("")
        assertEquals("", directory.currentPath)
        assertEquals(listOf("empty.txt"), directory.directoryContent.map { it.name })
        directory.removePathFromCache(null)
        assertFalse(directory.isPathInCache(null))
        assertTrue(directory.isContentValid(null))
        assertTrue(directory.isPathInCache(""))
    }

    @Test
    fun removingMissingPathAndClearingEmptyCacheAreNoOps() {
        val directory = DirectoryObject { 0L }
        directory.removePathFromCache("missing")
        directory.clear()

        assertEquals("", directory.currentPath)
        assertTrue(directory.directoryContent.isEmpty())
        assertFalse(directory.isPathInCache("missing"))
        assertTrue(directory.isContentValid("missing"))
    }
}
