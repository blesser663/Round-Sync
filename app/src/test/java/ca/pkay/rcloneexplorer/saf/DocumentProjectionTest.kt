package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentProjectionTest {
    private fun fileItem() =
        ListItem().apply {
            path = "/docs/a.txt"
            name = "a.txt"
            mimeType = "text/plain"
            size = 42
            lastModified = 1234
            isDir = false
        }

    @Test
    fun directoryAndFileFlagsStayExclusive() {
        val fileFlags = DocumentProjection.flags(fileItem())
        val dir = fileItem().apply { isDir = true }
        val dirFlags = DocumentProjection.flags(dir)
        assertTrue((fileFlags and Document.FLAG_SUPPORTS_WRITE) != 0)
        assertEquals(0, dirFlags and Document.FLAG_SUPPORTS_WRITE)
        assertTrue((dirFlags and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)
        assertEquals(0, fileFlags and Document.FLAG_DIR_SUPPORTS_CREATE)
    }

    @Test
    fun customProjectionPreservesRequestedColumnOrder() {
        val item = fileItem()
        val columns =
            arrayOf(
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_FLAGS,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
                Document.COLUMN_ICON,
            )
        val row = DocumentProjection.row(item, "rclone/remotes/remote:/docs/a.txt", columns)
        assertEquals("a.txt", row[0])
        assertEquals("rclone/remotes/remote:/docs/a.txt", row[1])
        assertEquals("text/plain", row[2])
        assertEquals(DocumentProjection.flags(item), row[3])
        assertEquals(42L, row[4])
        assertEquals(1234L, row[5])
        assertEquals(null, row[6])

        val defaultRow = DocumentProjection.defaultRow(item, "path")
        assertEquals("path", defaultRow[0])
        assertEquals("a.txt", defaultRow[1])
        assertEquals("text/plain", defaultRow[2])
    }

    @Test
    fun remoteProjectionUsesRenamedDisplayNameAndSettingsFlag() {
        val remote = RemoteItem("drive", "drive")
        val columns =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_FLAGS,
            )
        val row =
            DocumentProjection.remoteRow(
                remote,
                "rclone/remotes/drive:",
                columns,
                setOf("drive"),
            ) { "My Drive" }
        assertEquals("rclone/remotes/drive:", row[0])
        assertEquals("My Drive", row[1])
        assertEquals(Document.MIME_TYPE_DIR, row[2])
        val flags = row[3] as Int
        assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
        assertTrue((flags and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)

        val defaultRow = DocumentProjection.defaultRemoteRow(remote)
        assertEquals("rclone/remotes/drive:", defaultRow[0])
        assertEquals("drive", defaultRow[1])
        assertEquals(Document.MIME_TYPE_DIR, defaultRow[2])
        assertTrue(defaultRow.size == 6)
    }

    @Test
    fun remoteRootFlagsDoNotAdvertiseUnsupportedMutations() {
        val remote = RemoteItem("drive", "drive")
        val customFlags =
            DocumentProjection.remoteRow(
                remote,
                "rclone/remotes/drive:",
                arrayOf(Document.COLUMN_FLAGS),
                emptySet(),
            ) { it.name }[0] as Int
        val defaultFlags = DocumentProjection.defaultRemoteRow(remote)[3] as Int
        for (flags in listOf(customFlags, defaultFlags)) {
            assertEquals(0, flags and Document.FLAG_SUPPORTS_COPY)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_DELETE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_MOVE)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_RENAME)
            assertEquals(0, flags and Document.FLAG_SUPPORTS_WRITE)
            assertTrue((flags and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)
            assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
        }
    }
}
