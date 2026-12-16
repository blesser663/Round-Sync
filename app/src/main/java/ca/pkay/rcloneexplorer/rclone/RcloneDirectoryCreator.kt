package ca.pkay.rcloneexplorer.rclone

import android.content.Context
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/** Creates rclone directories without blocking the caller's dispatcher. */
internal class RcloneDirectoryCreator(
    private val context: Context,
    private val runner: RcloneProcessRunner,
) {
    fun makeDirectory(
        remote: RemoteItem,
        path: String?,
    ): Boolean {
        val command = makeDirectoryCommand(remote, path)
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                return false
            }
            true
        } catch (e: IOException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        } catch (e: InterruptedException) {
            FLog.e(TAG, "makeDirectory: error running rclone", e)
            false
        }
    }

    suspend fun makeDirectoryCancellable(
        remote: RemoteItem,
        path: String?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val command = makeDirectoryCommand(remote, path)
            try {
                val output = runner.captureCancellable(command, runner.getRcloneEnv())
                currentCoroutineContext().ensureActive()
                if (!output.accepted()) {
                    runner.logDiagnostic(output)
                    false
                } else {
                    true
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                FLog.e(TAG, "makeDirectoryCancellable: error running rclone", e)
                false
            } catch (e: InterruptedException) {
                currentCoroutineContext().ensureActive()
                FLog.e(TAG, "makeDirectoryCancellable: error running rclone", e)
                false
            }
        }

    private fun makeDirectoryCommand(
        remote: RemoteItem,
        path: String?,
    ): Array<String> {
        val localRemotePath =
            if (isLocalFilesystemRemote(remote)) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val newDir = remote.name + ":" + localRemotePath + path
        return runner.createCommandWithOptions("mkdir", newDir)
    }

    private fun isLocalFilesystemRemote(remote: RemoteItem): Boolean =
        when {
            !remote.isRemoteType(RemoteItem.LOCAL) -> false
            remote.isAlias -> false
            remote.isCrypt -> false
            else -> !remote.isCache
        }

    private companion object {
        const val TAG = "RcloneDirectoryCreator"
    }
}
