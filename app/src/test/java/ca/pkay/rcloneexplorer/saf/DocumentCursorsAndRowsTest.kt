package ca.pkay.rcloneexplorer.saf

import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentCursorsAndRowsTest {
    private val defaultProjection =
        arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )

    @Test
    fun extrasCursorsPreserveProjectionAndExposeExtras() {
        val projection = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID)

        val loading = DocumentCursors.loading(projection)
        assertEquals(listOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID), loading.columnNames.toList())
        assertTrue(loading.extras.getBoolean(DocumentsContract.EXTRA_LOADING))

        val error = DocumentCursors.error(projection, "failed", "try again")
        assertEquals("failed", error.extras.getString(DocumentsContract.EXTRA_ERROR))
        assertEquals("try again", error.extras.getString(DocumentsContract.EXTRA_INFO))
        assertTrue(!error.extras.getBoolean(DocumentsContract.EXTRA_LOADING))

        val info = DocumentCursors.info(projection, "no remotes")
        assertEquals("no remotes", info.extras.getString(DocumentsContract.EXTRA_INFO))
        assertNull(info.extras.getString(DocumentsContract.EXTRA_ERROR))
        assertEquals(projection.toList(), info.columnNames.toList())
    }

    @Test
    fun rootRowUsesRequestedColumnsAndRootCapabilities() {
        val factory =
            DocumentRowFactory(
                defaultDocumentProjection = defaultProjection,
                renamedRemotes = { emptySet() },
                renamedDisplayName = { it.name },
            )
        val columns =
            arrayOf(
                Document.COLUMN_FLAGS,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_SIZE,
            )

        val row = factory.rootRow(columns)

        val flags = row[0] as Int
        assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
        assertEquals(Document.MIME_TYPE_DIR, row[1])
        assertEquals(DocumentIds.ROOT_DOC_ID_VALUE, row[2])
        assertEquals(DocumentIds.ROOT_DOC_ID_VALUE, row[3])
        assertNull(row[4])
    }

    @Test
    fun rootRowDoesNotAdvertiseUnsupportedMutations() {
        val factory =
            DocumentRowFactory(
                defaultDocumentProjection = defaultProjection,
                renamedRemotes = { emptySet() },
                renamedDisplayName = { it.name },
            )
        val flags = factory.rootRow(arrayOf(Document.COLUMN_FLAGS))[0] as Int
        assertTrue((flags and Document.FLAG_SUPPORTS_SETTINGS) != 0)
        assertEquals(0, flags and Document.FLAG_DIR_SUPPORTS_CREATE)
        assertEquals(0, flags and Document.FLAG_SUPPORTS_COPY)
        assertEquals(0, flags and Document.FLAG_SUPPORTS_DELETE)
        assertEquals(0, flags and Document.FLAG_SUPPORTS_MOVE)
        assertEquals(0, flags and Document.FLAG_SUPPORTS_RENAME)
        assertEquals(0, flags and Document.FLAG_SUPPORTS_WRITE)
    }

    @Test
    fun fileRowsUseDefaultOrRequestedProjectionValues() {
        val factory =
            DocumentRowFactory(
                defaultDocumentProjection = defaultProjection,
                renamedRemotes = { emptySet() },
                renamedDisplayName = { it.name },
            )
        val item =
            ListItem().apply {
                path = "/docs/a.txt"
                name = "a.txt"
                mimeType = "text/plain"
                size = 7
                lastModified = 99
                isDir = false
            }

        val defaultRow = factory.fileRow(item, "rclone/remotes/drive:/docs/a.txt", defaultProjection)
        assertEquals("rclone/remotes/drive:/docs/a.txt", defaultRow[0])
        assertEquals("a.txt", defaultRow[1])
        assertEquals("text/plain", defaultRow[2])
        assertEquals(7L, defaultRow[4])
        assertEquals(99L, defaultRow[5])

        val customColumns = arrayOf(Document.COLUMN_SIZE, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SUMMARY)
        val customRow = factory.fileRow(item, "ignored-id", customColumns)
        assertEquals(7L, customRow[0])
        assertEquals("a.txt", customRow[1])
        assertNull(customRow[2])
    }

    @Test
    fun remoteRowsFilterSingleRemoteAndUseRenamedDisplayNameAndIcon() {
        val drive = RemoteItem("drive", "drive")
        val renamed = RemoteItem("photos", "drive")
        val factory =
            DocumentRowFactory(
                defaultDocumentProjection = defaultProjection,
                renamedRemotes = { setOf("drive") },
                renamedDisplayName = { "My Drive" },
            )
        val columns =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_FLAGS,
                Document.COLUMN_ICON,
            )

        val row = factory.remoteRow(drive, columns)
        assertEquals("rclone/remotes/drive:", row[0])
        assertEquals("My Drive", row[1])
        assertTrue(((row[2] as Int) and Document.FLAG_SUPPORTS_SETTINGS) != 0)
        assertEquals(drive.getRemoteIcon(), row[3])

        val defaultRemoteRow = factory.remoteRow(drive, defaultProjection)
        assertEquals("rclone/remotes/drive:", defaultRemoteRow[0])
        assertEquals(drive.displayName, defaultRemoteRow[1])

        val allCursor = MatrixCursor(columns)
        factory.addRemoteRows(allCursor, columns, listOf(drive, renamed), null)
        assertEquals(2, allCursor.count)

        val oneCursor = MatrixCursor(columns)
        factory.addRemoteRows(oneCursor, columns, listOf(drive, renamed), "photos")
        assertEquals(1, oneCursor.count)
        oneCursor.moveToFirst()
        assertEquals("rclone/remotes/photos:", oneCursor.getString(0))
        assertEquals("photos", oneCursor.getString(1))

        val missingCursor = MatrixCursor(columns)
        factory.addRemoteRows(missingCursor, columns, listOf(drive), "missing")
        assertEquals(0, missingCursor.count)
    }

    @Test
    fun bundleExtrasCanAlsoBeReadThroughDefaultMatrixCursorPath() {
        val cursor = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID))
        cursor.setExtras(Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) })
        assertTrue(cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
        val directUri = Uri.parse("content://example.test/item")
        cursor.setNotificationUri(
            org.robolectric.RuntimeEnvironment
                .getApplication()
                .contentResolver,
            directUri,
        )
        assertEquals(directUri, cursor.notificationUri)
    }
}
