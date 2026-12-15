package ca.pkay.rcloneexplorer.saf

import android.annotation.SuppressLint
import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem

/** Builds SAF document rows and capability flags from rclone metadata. */
internal object DocumentProjection {
    // see https://rclone.org/overview/#optional-features
    @SuppressLint("InlinedApi")
    fun flags(item: ListItem): Int {
        // There are actually some file managers (e.g. com.github.axet.filemanager)
        // that will openOutputStream() on a folder if it has FLAG_SUPPORTS_WRITE
        // set, so these two flags are exclusive.
        val dirFlags =
            if (item.isDir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
        return Document.FLAG_SUPPORTS_COPY or
            Document.FLAG_SUPPORTS_DELETE or
            Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_SUPPORTS_RENAME or
            dirFlags
    }

    @SuppressLint("InlinedApi")
    fun flags(item: RemoteItem): Int =
        Document.FLAG_SUPPORTS_COPY or
            Document.FLAG_SUPPORTS_DELETE or
            Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_SUPPORTS_WRITE or
            Document.FLAG_SUPPORTS_RENAME or
            Document.FLAG_DIR_SUPPORTS_CREATE

    fun defaultRow(
        item: ListItem,
        path: String,
    ): Array<Any?> =
        arrayOf(
            path,
            item.name,
            if (item.isDir) Document.MIME_TYPE_DIR else item.mimeType,
            flags(item),
            item.size,
            item.lastModified,
        )

    fun row(
        item: ListItem,
        path: String,
        columns: Array<String>,
    ): Array<Any?> {
        val result = arrayOfNulls<Any?>(columns.size)
        for (i in columns.indices) {
            val column = columns[i]
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> {
                    result[i] = path
                }

                Document.COLUMN_DISPLAY_NAME -> {
                    result[i] = item.name
                }

                Document.COLUMN_FLAGS -> {
                    result[i] = flags(item)
                }

                Document.COLUMN_MIME_TYPE -> {
                    result[i] = if (item.isDir) Document.MIME_TYPE_DIR else item.mimeType
                }

                Document.COLUMN_LAST_MODIFIED -> {
                    result[i] = item.lastModified
                }

                Document.COLUMN_SIZE -> {
                    result[i] = item.size
                }

                Document.COLUMN_ICON -> {
                    result[i] = null
                }

                Document.COLUMN_SUMMARY -> {
                    result[i] = null
                }
            }
        }
        return result
    }

    fun defaultRemoteRow(item: RemoteItem): Array<Any?> =
        arrayOf(
            DocumentIds.ROOT_DOC_PREFIX_VALUE + item.name + ":",
            item.displayName,
            Document.MIME_TYPE_DIR,
            flags(item),
            null,
            null,
        )

    fun remoteRow(
        item: RemoteItem,
        documentId: String,
        columns: Array<String>,
        renamedRemotes: Set<String>,
        renamedDisplayName: (RemoteItem) -> String?,
    ): Array<Any?> {
        val result = arrayOfNulls<Any?>(columns.size)
        for (i in columns.indices) {
            val column = columns[i]
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> {
                    result[i] = documentId
                }

                Document.COLUMN_DISPLAY_NAME -> {
                    result[i] =
                        if (renamedRemotes.contains(item.name)) {
                            renamedDisplayName(item)
                        } else {
                            item.name
                        }
                }

                Document.COLUMN_FLAGS -> {
                    result[i] = Document.FLAG_SUPPORTS_SETTINGS or flags(item)
                }

                Document.COLUMN_MIME_TYPE -> {
                    result[i] = Document.MIME_TYPE_DIR
                }

                Document.COLUMN_ICON -> {
                    result[i] = item.getRemoteIcon()
                }
            }
        }
        return result
    }
}
