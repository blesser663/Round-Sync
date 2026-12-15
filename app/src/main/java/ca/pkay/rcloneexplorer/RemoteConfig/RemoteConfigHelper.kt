package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.os.Environment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

object RemoteConfigHelper {
    @JvmStatic
    fun getRemotePath(
        path: String,
        selectedRemote: RemoteItem,
    ): String {
        val localRoot =
            if (selectedRemote.isRemoteType(RemoteItem.LOCAL)) {
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                null
            }
        return resolvePath(path, selectedRemote.name, localRoot)
    }

    internal fun resolvePath(
        path: String,
        name: String,
        localRoot: String?,
    ): String {
        val prefix = if (localRoot == null) "$name:" else "$localRoot/"
        return if (path == "//$name") prefix else prefix + path
    }

    @JvmStatic
    suspend fun updateAndWait(
        context: Context,
        options: ArrayList<String>,
    ): Boolean = executeConfigCommand(RemoteConfigOperation.UPDATE, options, context.appContainer.rclone)

    @JvmStatic
    suspend fun setupAndWait(
        context: Context,
        options: ArrayList<String>,
    ): Boolean = executeConfigCommand(RemoteConfigOperation.CREATE, options, context.appContainer.rclone)

    @JvmStatic
    suspend fun enableSaf(context: Context): Boolean {
        val options =
            arrayListOf(
                SafConstants.SAF_REMOTE_NAME,
                "webdav",
                "url",
                SafConstants.SAF_REMOTE_URL,
                "user",
                SafAccessProvider.getUser(context),
                "pass",
                SafAccessProvider.getPassword(context),
            )
        return setupAndWait(context, options)
    }
}

internal suspend fun executeConfigCommand(
    operation: RemoteConfigOperation,
    options: ArrayList<String>,
    rclone: Rclone,
): Boolean {
    val process = startConfigProcess(rclone, operation, options) ?: return false
    return awaitConfigProcess(process) == 0
}

internal suspend fun startConfigProcess(
    rclone: Rclone,
    operation: RemoteConfigOperation,
    options: MutableList<String>,
): Process? {
    var startedProcess: Process? = null
    return try {
        withContext(Dispatchers.IO) {
            val process =
                when (operation) {
                    RemoteConfigOperation.CREATE -> rclone.configCreate(options)
                    RemoteConfigOperation.UPDATE -> rclone.configUpdate(options)
                }
            startedProcess = process
            if (process != null && coroutineContext[Job]?.isActive != true) {
                process.destroy()
                startedProcess = null
                throw CancellationException("Remote config operation was cancelled")
            }
            process
        }
    } catch (e: CancellationException) {
        startedProcess?.destroy()
        throw e
    }
}

private suspend fun awaitConfigProcess(process: Process): Int =
    try {
        runInterruptible(Dispatchers.IO) { process.waitFor() }
    } catch (e: CancellationException) {
        process.destroy()
        throw e
    }

internal class RemoteConfigSubmissionGate {
    private var job: Job? = null

    fun isSubmitting(): Boolean = job?.isActive == true

    fun submit(
        scope: CoroutineScope,
        onStart: () -> Unit = {},
        block: suspend () -> Unit,
    ): Boolean {
        if (isSubmitting()) {
            return false
        }
        lateinit var startedJob: Job
        startedJob =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } finally {
                    clear(startedJob)
                }
            }
        job = startedJob
        onStart()
        startedJob.start()
        return true
    }

    fun cancel() {
        val current = job
        job = null
        current?.cancel()
    }

    @Synchronized
    private fun clear(owner: Job) {
        if (job === owner) {
            job = null
        }
    }
}
