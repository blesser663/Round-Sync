package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProviderMutationSupportTest {
    private class MapCache : ProviderDocumentCache {
        val items = HashMap<String, ListItem>()

        override fun findItem(shortDocumentId: String): ListItem? = items[shortDocumentId]

        override fun resolveItem(shortDocumentId: String): ListItem? = items[shortDocumentId]

        override fun refreshDirectory(directoryDocumentId: String): Boolean = true

        override fun putSticky(
            shortDocumentId: String,
            item: ListItem,
        ) {
            items[shortDocumentId] = item
        }

        override fun remove(shortDocumentId: String) {
            items.remove(shortDocumentId)
        }
    }

    @Test
    fun sanitizeNameReplacesPathSeparators() {
        assertEquals("plain.txt", sanitizeName("plain.txt"))
        assertEquals("a_b_c", sanitizeName("a/b/c"))
        assertEquals("_leading_", sanitizeName("/leading/"))
    }

    @Test
    fun rejectDirectoryDescendantTargetOnlyRejectsDirectorySelfAndDescendants() {
        rejectDirectoryDescendantTarget("remote:/dir", isDirectory = false, "remote:/dir")
        rejectDirectoryDescendantTarget("remote:/dir", isDirectory = true, "remote:/dest")

        val self =
            assertThrows(IllegalArgumentException::class.java) {
                rejectDirectoryDescendantTarget("remote:/dir", isDirectory = true, "remote:/dir")
            }
        assertEquals("Cannot move or copy a directory into itself or a descendant", self.message)

        val descendant =
            assertThrows(IllegalArgumentException::class.java) {
                rejectDirectoryDescendantTarget("remote:/dir", isDirectory = true, "remote:/dir/child")
            }
        assertEquals("Cannot move or copy a directory into itself or a descendant", descendant.message)
    }

    @Test
    fun chooseUniqueChildSuffixesCollisionsAndCanExcludeSource() {
        val cache = MapCache()
        val parent = "rclone/remotes/remote:/dir"
        cache.items["remote:/dir/file.txt"] = ListItem()
        cache.items["remote:/dir/file.txt (2)"] = ListItem()

        val (name, shortId) = chooseUniqueChild(cache, parent, "file.txt")
        assertEquals("file.txt (3)", name)
        assertEquals("remote:/dir/file.txt (3)", shortId)

        val (excludedName, excludedId) =
            chooseUniqueChild(cache, parent, "file.txt", excludeShortId = "remote:/dir/file.txt")
        assertEquals("file.txt", excludedName)
        assertEquals("remote:/dir/file.txt", excludedId)
    }

    @Test
    fun reserveUniqueTargetLockedReturnsNullWhenOnlySourceMatches() {
        val cache = MapCache()
        val parent = "rclone/remotes/remote:/dir"
        cache.items["remote:/dir/file.txt"] = ListItem()

        val reserved =
            reserveUniqueTargetLocked(
                cache = cache,
                rootedParent = parent,
                safeName = "file.txt",
                sourceItem = ListItem().apply { isDir = false },
                excludeShortId = "remote:/dir/file.txt",
            )

        assertEquals(null, reserved)
        assertTrue(cache.items.size == 1)
    }
}
