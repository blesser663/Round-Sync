package ca.pkay.rcloneexplorer.sharing

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import ca.pkay.rcloneexplorer.util.FLog
import java.io.InputStream

internal interface ShareContentSource {
    fun resolveDisplayName(uri: Uri): String?

    fun openInputStream(uri: Uri): InputStream?
}

internal class ContentResolverShareSource(
    private val resolver: ContentResolver,
) : ShareContentSource {
    override fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == null || uri.path == null) {
            FLog.w(TAG, "Can't copy invalid shared uri")
            return null
        }
        return try {
            resolveName(uri)
        } catch (e: SecurityException) {
            FLog.e(TAG, "Copy permission error: ", e)
            null
        }
    }

    override fun openInputStream(uri: Uri): InputStream? = resolver.openInputStream(uri)

    private fun resolveName(uri: Uri): String = queryDisplayName(uri) ?: uri.pathSegments.lastOrNull() ?: UNNAMED

    private fun queryDisplayName(uri: Uri): String? {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        var resolved: String? = null
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    resolved = cursor.getString(index)
                }
            }
        }
        return resolved
    }

    companion object {
        private const val TAG = "SharingActivity"
        private const val UNNAMED = "unnamed"
    }
}
