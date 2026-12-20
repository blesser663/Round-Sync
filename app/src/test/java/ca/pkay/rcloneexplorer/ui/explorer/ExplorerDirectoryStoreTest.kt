package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerDirectoryStoreTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String = name,
        size: Long = 10,
    ) = FileItem(remote, path, name, size, "2026-06-01T00:00:00Z", "text/plain", false, false)

    @Test
    fun cacheOperationsBumpRevisionOncePerOperation() {
        var now = 0L
        val store = ExplorerDirectoryStore { now }
        val first = file("a.txt")
        val second = file("b.txt", size = 20)
        val folderItem = file("c.txt", path = "folder/c.txt")

        assertEquals(0L, store.revision)
        assertFalse(store.isPathInCache("//drive"))

        store.setPath("//drive")
        assertEquals(1L, store.revision)
        assertFalse(store.isPathInCache("//drive"))

        store.set("//drive", listOf(first))
        assertEquals(2L, store.revision)
        assertEquals(listOf(first), store.content)
        assertTrue(store.isPathInCache("//drive"))

        now += 10
        store.setContent(listOf(second))
        assertEquals(3L, store.revision)
        assertEquals(listOf(second), store.content)

        store.set("folder", listOf(folderItem))
        assertEquals(4L, store.revision)
        store.setPath("//drive")
        assertEquals(5L, store.revision)
        store.restoreFromCache("//drive")
        assertEquals(6L, store.revision)
        assertEquals(listOf(second), store.content)

        val beforeClearAndSet = store.revision
        store.clearAndSetPath("folder")
        assertEquals(beforeClearAndSet + 1, store.revision)
        assertFalse(store.isPathInCache("//drive"))
        assertTrue(store.content.isEmpty())

        store.clear()
        assertFalse(store.isPathInCache("folder"))
        assertTrue(store.content.isEmpty())
    }

    @Test
    fun contentCopySharesSnapshotUntilContentChanges() {
        val store = ExplorerDirectoryStore { 0L }
        store.set("//drive", listOf(file("a.txt")))

        val first = store.contentCopy
        assertSame(first, store.contentCopy)
        assertEquals(listOf("a.txt"), first.map { it.name })
        assertEquals(listOf("a.txt"), store.content.map { it.name })

        store.setContent(listOf(file("b.txt")))
        val second = store.contentCopy
        assertNotSame(first, second)
        assertSame(second, store.contentCopy)
        assertEquals(listOf("b.txt"), second.map { it.name })
        assertEquals(listOf("b.txt"), store.content.map { it.name })

        store.setPath("//drive")
        val third = store.contentCopy
        assertNotSame(second, third)
        assertSame(third, store.contentCopy)
    }

    @Test
    fun sortOnlyContentUpdatePreservesExpiryAndBumpsRevision() {
        var now = 0L
        val store = ExplorerDirectoryStore { now }
        store.set("//drive", listOf(file("b.txt"), file("a.txt")))
        now = 10 * 60 * 1000L

        store.setContent(listOf(file("a.txt"), file("b.txt")), refreshTimestamp = false)

        assertEquals(2L, store.revision)
        assertFalse(store.isContentValid("//drive"))
        assertEquals(listOf("a.txt", "b.txt"), store.content.map { it.name })
        store.restoreFromCache("//drive")
        assertEquals(listOf("a.txt", "b.txt"), store.content.map { it.name })
        assertFalse(store.isContentValid("//drive"))
    }

    @Test
    fun contentValidityUsesInjectedClockAndUncachedPathsStayValid() {
        var now = 1_000L
        val store = ExplorerDirectoryStore { now }
        store.set("//drive", listOf(file("a.txt")))

        assertTrue(store.isContentValid("//drive"))
        assertTrue(store.isContentValid("uncached"))
        now += 5 * 60 * 1000L - 1
        assertTrue(store.isContentValid("//drive"))
        now += 1
        assertFalse(store.isContentValid("//drive"))

        store.removePathFromCache("//drive")
        assertFalse(store.isPathInCache("//drive"))
        assertTrue(store.isContentValid("//drive"))
    }
}
