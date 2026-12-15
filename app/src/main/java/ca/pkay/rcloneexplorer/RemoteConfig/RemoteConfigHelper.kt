package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.os.Environment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.config.ConfigFileCoordinator
import ca.pkay.rcloneexplorer.process.ProcessRequest
import ca.pkay.rcloneexplorer.rclone.RcloneConfigReadException
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.SafConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
): Boolean =
    ConfigFileCoordinator.withTransaction {
        val process = startConfigProcess(rclone, operation, options) ?: return@withTransaction false
        awaitConfigProcess(process) == 0
    }

internal suspend fun executeRemoteConfigSubmission(
    command: RemoteConfigCommand,
    useOauth: Boolean,
    rclone: Rclone,
    context: Context,
): Boolean =
    if (useOauth) {
        OauthHelper.createOptionsWithOauth(command.operation, command.options, rclone, context)
    } else {
        executeConfigCommand(command.operation, command.options, rclone)
    }

/**
 * Loads one edit target's config off the main thread. Cancellation destroys the pending
 * native `rclone config dump` process instead of leaving it running in the background.
 */
internal suspend fun loadRemoteConfigForEdit(
    rclone: Rclone,
    remoteName: String?,
): HashMap<String, String> {
    val targetName = remoteName?.takeIf { it.isNotBlank() } ?: configReadFailure("Missing edit remote name")
    val request = ProcessRequest()
    return coroutineScope {
        val cancellationWatcher =
            launch {
                try {
                    awaitCancellation()
                } finally {
                    request.cancel()
                }
            }
        try {
            val config =
                withContext(Dispatchers.IO) {
                    runInterruptible {
                        rclone.getConfigOrThrow(targetName, request)
                    }
                }
            currentCoroutineContext().ensureActive()
            config ?: configReadFailure("Remote config not found: $targetName")
        } catch (e: CancellationException) {
            request.cancel()
            throw e
        } catch (e: RcloneConfigReadException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancellationWatcher.cancel()
        }
    }
}

private fun configReadFailure(message: String): Nothing = throw RcloneConfigReadException(message)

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
            if (process != null && !currentCoroutineContext().isActive) {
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

private suspend fun awaitConfigProcess(process: Process): Int {
    var exited = false
    try {
        val exitCode = runInterruptible(Dispatchers.IO) { process.waitFor() }
        exited = true
        return exitCode
    } finally {
        if (!exited) {
            process.destroy()
        }
    }
}

internal class RemoteConfigSubmissionGate {
    private var job: Job? = null

    @Synchronized
    fun isSubmitting(): Boolean = job?.isActive == true

    @Synchronized
    fun submit(
        scope: CoroutineScope,
        onStart: () -> Unit = {},
        block: suspend () -> Unit,
    ): Boolean {
        if (isSubmitting() || !scope.isActive) {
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
        val started = startedJob.start()
        if (started) {
            onStart()
        } else {
            clear(startedJob)
        }
        return started
    }

    @Synchronized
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
