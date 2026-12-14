package ca.pkay.rcloneexplorer.RemoteConfig

import ca.pkay.rcloneexplorer.appContainer
import android.content.Context
import android.os.Environment
import android.widget.Toast
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.SafConstants

object RemoteConfigHelper {
    @JvmStatic
    fun getRemotePath(path: String, selectedRemote: RemoteItem): String {
        val localRoot = if (selectedRemote.isRemoteType(RemoteItem.LOCAL)) {
            Environment.getExternalStorageDirectory().absolutePath
        } else null
        return resolvePath(path, selectedRemote.name, localRoot)
    }

    internal fun resolvePath(path: String, name: String, localRoot: String?): String {
        val prefix = if (localRoot == null) "$name:" else "$localRoot/"
        return if (path == "//$name") prefix else prefix + path
    }

    @JvmStatic
    fun updateAndWait(context: Context, options: ArrayList<String>) {
        reportResult(context, context.appContainer.rclone.configUpdate(options))
    }

    @JvmStatic
    fun setupAndWait(context: Context, options: ArrayList<String>) {
        reportResult(context, context.appContainer.rclone.configCreate(options))
    }

    private fun reportResult(context: Context, process: Process?) {
        if (process != null && awaitExit(process) == 0) {
            Toasty.success(context, context.getString(R.string.remote_creation_success), Toast.LENGTH_SHORT, true).show()
        } else {
            Toasty.error(context, context.getString(R.string.error_creating_remote), Toast.LENGTH_SHORT, true).show()
        }
    }

    private fun awaitExit(process: Process): Int {
        var interrupted = false
        try {
            while (true) {
                try {
                    return process.waitFor()
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    @JvmStatic
    fun enableSaf(context: Context) {
        val options = arrayListOf(
            SafConstants.SAF_REMOTE_NAME, "webdav",
            "url", SafConstants.SAF_REMOTE_URL,
            "user", SafAccessProvider.getUser(context),
            "pass", SafAccessProvider.getPassword(context)
        )
        setupAndWait(context, options)
    }
}
