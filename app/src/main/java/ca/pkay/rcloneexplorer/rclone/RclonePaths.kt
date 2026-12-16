package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Build
import android.os.Environment
import ca.pkay.rcloneexplorer.Items.RemoteItem

/**
 * Raised when the managed local storage volume is unavailable. Callers must fail the
 * operation instead of substituting an unrelated internal directory.
 */
internal class LocalStorageUnavailableException : Exception("Managed local storage is unavailable")

/** Resolves managed local-remote paths without depending on the rclone facade. */
internal object RclonePaths {
    fun usesManagedLocalStorage(item: RemoteItem): Boolean =
        item.isRemoteType(RemoteItem.LOCAL) &&
            !item.isCrypt &&
            !item.isAlias &&
            !item.isCache &&
            !item.isPathAlias

    fun localRemotePathPrefix(
        item: RemoteItem,
        context: Context,
    ): String {
        if (item.isPathAlias) {
            return ""
        }
        // lower version boundary check if legacy external storage = false
        return if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            (context.getExternalFilesDir(null) ?: throw LocalStorageUnavailableException())
                .absolutePath
        } else {
            Environment.getExternalStorageDirectory().absolutePath
        }
    }
}
