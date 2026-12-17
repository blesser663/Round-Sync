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
        startAtRoot: Boolean = false,
    ): Boolean {
        val command =
            try {
                makeDirectoryCommand(remote, path, startAtRoot)
            } catch (e: LocalStorageUnavailableException) {
                FLog.e(TAG, "makeDirectory: managed local storage unavailable for '${remote.name}'", e)
                return false
            }
        return try {
            val output = runner.capture(command, runner.getRcloneEnv())
            if (!output.accepted()) {
                runner.logDiagnostic(output)
                false
            } else {
                true
            }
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
        startAtRoot: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val command = makeDirectoryCommand(remote, path, startAtRoot)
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
            } catch (e: LocalStorageUnavailableException) {
                FLog.e(TAG, "makeDirectoryCancellable: managed local storage unavailable for '${remote.name}'", e)
                false
            }
        }

    private fun makeDirectoryCommand(
        remote: RemoteItem,
        path: String?,
        startAtRoot: Boolean,
    ): Array<String> {
        val localRemotePath =
            if (RclonePaths.usesManagedLocalStorage(remote)) {
                RclonePaths.localRemotePathPrefix(remote, context) + "/"
            } else {
                ""
            }
        val newDir = resolveRootModePath(remote, localRemotePath, path, startAtRoot)
        return runner.createCommandWithOptions("mkdir", newDir)
    }

    private companion object {
        const val TAG = "RcloneDirectoryCreator"
    }
}
