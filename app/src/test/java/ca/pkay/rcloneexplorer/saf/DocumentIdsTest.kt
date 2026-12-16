package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentIdsTest {
    @Test
    fun parentAndChildNamesHandleRootsAndTrailingSlashes() {
        assertEquals("remote:", DocumentIds.getParent("remote:child"))
        assertEquals("remote:parent", DocumentIds.getParent("remote:parent/child/"))
        assertEquals("remotes/remote:/parent", DocumentIds.getParent("remotes/remote:/parent/child"))
        assertEquals("item", DocumentIds.getChildName("remotes/remote:/dir/item"))
        assertEquals("dir", DocumentIds.getChildName("remotes/remote:/dir/"))
    }

    @Test
    fun rootedIdsAreNormalizedAndRooted() {
        assertEquals("remote:/item", DocumentIds.getShortId(DocumentIds.ROOT_DOC_PREFIX_VALUE + "remote:/item"))
        assertEquals(
            DocumentIds.ROOT_DOC_PREFIX_VALUE + "remote:/item",
            DocumentIds.getRootedDocumentId("remote:/item"),
        )
        assertTrue(DocumentIds.isRemoteDocument(DocumentIds.ROOT_DOC_PREFIX_VALUE + "gdrive:"))
        assertFalse(DocumentIds.isRemoteDocument(DocumentIds.ROOT_DOC_PREFIX_VALUE + "gdrive:/x"))
    }

    @Test
    fun targetDocumentIdRejectsRootedIdsAndBuildsChildren() {
        assertEquals(
            "remotes/remote:/item",
            DocumentIds.getTargetDocumentId("remotes/remote:/dir/item", "remotes/remote:/"),
        )
        assertEquals("remotes/remote:/child", DocumentIds.getTargetByChild("remotes/remote:", "child"))
        var threw = false
        try {
            DocumentIds.getTargetDocumentId(DocumentIds.ROOT_DOC_PREFIX_VALUE + "remote:/x", "remotes/remote:")
        } catch (e: DocumentIds.DocumentIdException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun sortingDecodesAscendingAndDescendingSingleColumns() {
        val a =
            ListItem().apply {
                name = "a"
                size = 1
                lastModified = 10
            }
        val b =
            ListItem().apply {
                name = "b"
                size = 5
                lastModified = 20
            }
        val asc = DocumentSorting.comparator("${Document.COLUMN_DISPLAY_NAME} ASC")
        val desc = DocumentSorting.comparator("${Document.COLUMN_SIZE} DESC")
        assertTrue(asc.compare(a, b) > 0)
        assertTrue(desc.compare(a, b) < 0)
        assertEquals(0, DocumentSorting.comparator(null).compare(a, b))
    }

    @Test
    fun canonicalHelpersNormalizeRootsTrailingSlashesAndItemPaths() {
        assertEquals(
            "remote:/dir/file.txt",
            DocumentIds.getCanonicalDocumentId("rclone/remotes/remote://dir/file.txt/"),
        )
        assertEquals("remote:/", DocumentIds.getCanonicalDocumentId("remote:"))
        assertEquals("remote:/", DocumentIds.getCanonicalDocumentId("remote:/"))
        assertEquals("remote:/dir/file.txt", DocumentIds.getItemDocumentId("remote", "dir/file.txt"))
        assertEquals("", DocumentIds.getPathAfterColon("rclone/remotes/remote:"))
        assertEquals("dir", DocumentIds.getPathAfterColon("remote:/dir/"))
        assertThrows(IllegalArgumentException::class.java) {
            DocumentIds.getCanonicalDocumentId("rclone/remotes")
        }
    }
}
