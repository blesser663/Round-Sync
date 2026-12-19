package ca.pkay.rcloneexplorer.saf

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.LoadError
import ca.pkay.rcloneexplorer.util.FLog

/** Builds SAF query cursors and maps directory-load failures to user-visible messages. */
internal class ProviderCursorFactory(
    private val context: Context,
    private val contentResolver: ContentResolver,
    private val rowFactory: DocumentRowFactory,
) {
    fun directoryCursor(
        columns: Array<String>,
        items: List<RcloneRcd.ListItem>,
        remoteName: String,
        sortOrder: String?,
        notificationUri: Uri,
    ): Cursor {
        val cursor = MatrixCursor(columns)
        cursor.setNotificationUri(contentResolver, notificationUri)
        for (item in items.sortedWith(DocumentSorting.comparator(sortOrder))) {
            val path = item.path ?: item.name ?: continue
            val shortId = DocumentIds.getItemDocumentId(remoteName, path)
            cursor.addRow(
                rowFactory.fileRow(item, DocumentIds.getRootedDocumentId(shortId), columns),
            )
        }
        return cursor
    }

    fun cachedDocumentCursor(
        cached: RcloneRcd.ListItem,
        shortId: String,
        actualProjection: Array<String>,
        documentId: String,
    ): Cursor {
        val rowItem = withResolvedMimeType(cached)
        FLog.v(
            TAG,
            "queryDocument(%s): %s, %s, %s, %d",
            documentId,
            rowItem.path,
            rowItem.mimeType,
            rowItem.name,
            rowItem.lastModified,
        )
        val cursor = MatrixCursor(actualProjection)
        cursor.addRow(
            rowFactory.fileRow(rowItem, DocumentIds.getRootedDocumentId(shortId), actualProjection),
        )
        return cursor
    }

    private fun withResolvedMimeType(item: RcloneRcd.ListItem): RcloneRcd.ListItem {
        val path = item.path
        val mimeType = if (path != null) FileItem.getMimeType(item.mimeType, path) else null
        return if (mimeType == null || mimeType == item.mimeType) {
            item
        } else {
            RcloneRcd.ListItem().apply {
                this.path = item.path
                name = item.name
                this.mimeType = mimeType
                size = item.size
                lastModified = item.lastModified
                isDir = item.isDir
            }
        }
    }

    fun loadingCursor(
        columns: Array<String>,
        notificationUri: Uri?,
    ): Cursor {
        val cursor = DocumentCursors.loading(columns)
        notificationUri?.let {
            cursor.setNotificationUri(contentResolver, it)
        }
        return cursor
    }

    fun nullContentCursor(
        columns: Array<String>,
        notificationUri: Uri? = null,
    ): Cursor {
        val message = context.getString(R.string.virtual_content_provider_null_content)
        val cursor = DocumentCursors.error(columns, message, message)
        notificationUri?.let {
            cursor.setNotificationUri(contentResolver, it)
        }
        return cursor
    }

    fun errorCursor(
        columns: Array<String>,
        error: LoadError,
        notificationUri: Uri?,
    ): Cursor {
        val message =
            when (error) {
                LoadError.ServiceUnavailable -> {
                    context.getString(R.string.virtual_content_provider_service_error)
                }

                LoadError.NullContent -> {
                    context.getString(R.string.virtual_content_provider_null_content)
                }

                LoadError.LocalStorageUnavailable -> {
                    context.getString(R.string.local_storage_unavailable)
                }

                is LoadError.Rcd -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        error.message ?: "unknown error",
                    )
                }

                is LoadError.Unexpected -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        error.message ?: "unknown error",
                    )
                }

                LoadError.Cancelled -> {
                    context.getString(
                        R.string.virtual_content_provider_exception_error,
                        "cancelled",
                    )
                }
            }
        val info =
            if (error == LoadError.NullContent || error == LoadError.LocalStorageUnavailable) {
                message
            } else {
                context.getString(R.string.virtual_content_provider_exception_advice)
            }
        val cursor = DocumentCursors.error(columns, message, info)
        notificationUri?.let {
            cursor.setNotificationUri(contentResolver, it)
        }
        return cursor
    }

    companion object {
        private const val TAG = "VirtualContentProvider"
    }
}
