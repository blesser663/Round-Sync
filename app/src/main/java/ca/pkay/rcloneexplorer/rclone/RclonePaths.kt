package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import android.os.Build
import android.os.Environment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import java.io.File

/** Resolves managed local-remote paths without depending on the rclone facade. */
internal object RclonePaths {
    fun localRemotePathPrefix(item: RemoteItem, context: Context): String {
        if (item.isPathAlias) {
            return ""
        }
        // lower version boundary check if legacy external storage = false
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            val extDir = context.getExternalFilesDir(null)
            if (null != extDir) {
                return extDir.absolutePath
            } else {
                val internalDir = context.filesDir
                val fallbackLocal = File(internalDir, "fallback-local")
                if (!fallbackLocal.exists() && !fallbackLocal.mkdir()) {
                    throw IllegalStateException()
                }
                return fallbackLocal.absolutePath
            }
        } else {
            return Environment.getExternalStorageDirectory().absolutePath
        }
    }
}
