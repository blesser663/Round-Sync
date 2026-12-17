package ca.pkay.rcloneexplorer.saf

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.saf.ProviderDirectoryLoader.LoadError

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
}
