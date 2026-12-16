package ca.pkay.rcloneexplorer.saf

import android.annotation.SuppressLint
import android.database.MatrixCursor
import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem

/** Builds provider rows for roots, files and remotes in requested column order. */
internal class DocumentRowFactory(
    private val defaultDocumentProjection: Array<String>,
    private val renamedRemotes: () -> Set<String>,
    private val renamedDisplayName: (RemoteItem) -> String?,
) {
    @SuppressLint("InlinedApi")
    fun rootRow(columns: Array<String>): Array<Any?> {
        val row = arrayOfNulls<Any?>(columns.size)
        for (i in columns.indices) {
            row[i] =
                when (columns[i]) {
                    Document.COLUMN_FLAGS -> {
                        Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or
                            Document.FLAG_SUPPORTS_COPY or Document.FLAG_SUPPORTS_MOVE or
                            Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_SETTINGS
                    }

                    Document.COLUMN_DOCUMENT_ID,
                    Document.COLUMN_DISPLAY_NAME,
                    -> {
                        DocumentIds.ROOT_DOC_ID_VALUE
                    }

                    Document.COLUMN_MIME_TYPE -> {
                        Document.MIME_TYPE_DIR
                    }

                    else -> {
                        null
                    }
                }
        }
        return row
    }

    fun fileRow(
        item: ListItem,
        rootedDocumentId: String,
        columns: Array<String>,
    ): Array<Any?> =
        if (columns === defaultDocumentProjection) {
            DocumentProjection.defaultRow(item, rootedDocumentId)
        } else {
            DocumentProjection.row(item, rootedDocumentId, columns)
        }

    fun remoteRow(
        item: RemoteItem,
        columns: Array<String>,
    ): Array<Any?> {
        val documentId = DocumentIds.ROOT_DOC_PREFIX_VALUE + item.name + ":"
        if (columns === defaultDocumentProjection) {
            return DocumentProjection.defaultRemoteRow(item)
        }
        return DocumentProjection.remoteRow(
            item,
            documentId,
            columns,
            renamedRemotes(),
            renamedDisplayName,
        )
    }

    fun addRemoteRows(
        cursor: MatrixCursor,
        projection: Array<String>,
        remotes: Collection<RemoteItem>,
        remoteName: String?,
    ) {
        if (remoteName != null) {
            val item = remotes.firstOrNull { it.name == remoteName } ?: return
            cursor.addRow(remoteRow(item, projection))
            return
        }
        for (item in remotes) {
            cursor.addRow(remoteRow(item, projection))
        }
    }
}
