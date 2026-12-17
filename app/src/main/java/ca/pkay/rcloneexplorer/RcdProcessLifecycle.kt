package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rcd.RcdProcessCleanup
import ca.pkay.rcloneexplorer.util.FLog
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

private const val TAG = "RcloneRcd"

private const val RUNNING = 0
private const val EXITED = -1
private const val ERROR = 1

internal data class RcdProcessLaunch(
    val port: Int,
    val parameters: Array<String>,
    val environment: Array<String>,
)

internal class RcdStartException(
    cause: IOException,
) : RuntimeException(cause)

/**
 * Owns the rcd child process lifetime, port selection and bounded
 * shutdown/restart cleanup for [RcloneRcd].
 */
internal class RcdProcessLifecycle(
    private val executor: ProcessExecutor,
    private val cleanup: RcdProcessCleanup,
    private val launch: () -> RcdProcessLaunch,
    private val onMonitorStart: () -> Unit,
    private val onMonitorStop: () -> Unit,
) {
    @Volatile
    private var rcd: Process? = null

    @Volatile
    private var stopped = false

    var port: Int = 0
        private set

    /**
     * Starts the rclone daemon subprocess and a job monitor thread
     */
    @Synchronized
    fun start() {
        if (isAlive()) return
        check(cleanupPreviousProcess()) {
            "Previous rclone process is still running; refusing to spawn a duplicate"
        }
        stopped = false
        var process: Process? = null
        var started = false
        try {
            FLog.d(TAG, "startRcd: starting rclone process")
            val spec = launch()
            process =
                try {
                    executor.daemon(spec.parameters, spec.environment)
                } catch (e: IOException) {
                    FLog.e(TAG, "startRcd: error", e)
                    throw RcdStartException(e)
                }
            port = spec.port
            rcd = process
            onMonitorStart()
            started = true
        } finally {
            if (!started) {
                stopped = true
                if (rcd === process) {
                    rcd = null
                }
                onMonitorStop()
                process?.let(cleanup::destroyWithRetry)
            }
        }
    }

    private fun cleanupPreviousProcess(): Boolean {
        val previous = rcd
        rcd = null
        onMonitorStop()
        cleanup.retryPending()
        previous?.let(cleanup::destroyWithRetry)
        return !cleanup.hasPending()
    }

    /**
     * Stop the rcd server
     */
    @Synchronized
    fun stop() {
        cleanup.retryPending()
        stopProcess(async = false)
    }

    @Synchronized
    fun stopAfterFailedStart() {
        stopProcess(async = false)
    }

    @Synchronized
    fun stopAsync() {
        cleanup.retryPendingAsync()
        stopProcess(async = true)
    }

    private fun stopProcess(async: Boolean) {
        stopped = true
        val process = rcd
        rcd = null
        onMonitorStop()
        process?.let {
            FLog.d(TAG, "Stopping Rclone")
            if (async) {
                cleanup.destroyWithRetryAsync(it)
            } else {
                cleanup.destroyWithRetry(it)
            }
        }
    }

    /**
     * Check if the server is still alive
     */
    fun isAlive(): Boolean {
        val process = rcd ?: return false
        return !stopped && processState(process) == RUNNING
    }

    // A live child can still be initializing its HTTP listener.
    fun awaitListening(): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        var listening = false
        while (!listening && isAlive() && System.nanoTime() < deadline) {
            listening =
                try {
                    Socket().use {
                        it.connect(InetSocketAddress("localhost", port), 100)
                    }
                    isAlive()
                } catch (_: IOException) {
                    try {
                        Thread.sleep(40)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        FLog.d(TAG, "awaitListening interrupted", e)
                        break
                    }
                    false
                }
        }
        return listening
    }

    fun hasCrashed(): Boolean {
        val process = rcd ?: return false
        return processState(process) == ERROR
    }

    /**
     * Retrieve the process state
     * @param process
     * @return 0: running, -1 exited normally, 1 exited with error
     */
    @Suppress("SwallowedException")
    private fun processState(process: Process): Int =
        try {
            if (process.exitValue() != 0) ERROR else EXITED
        } catch (e: IllegalThreadStateException) {
            RUNNING
        }
}
