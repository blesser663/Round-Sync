package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Destroys [process] when the worker coroutine is cancelled so blocking stream
 * reads and waitFor calls can return and clean up.
 */
internal suspend fun <T> watchProcess(
    process: Process,
    destroyGraceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS,
    block: suspend () -> T,
): T =
    coroutineScope {
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    // The enclosing work was cancelled or the block completed.
                } finally {
                    process.destroyQuietly(destroyGraceMillis)
                }
            }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

/**
 * Sends a graceful termination signal and escalates to a forced destroy if the
 * child is still running after [graceMillis]. Graceful first gives rclone time to
 * release bisync locks; escalation prevents an unresponsive child from pinning a
 * worker forever.
 */
internal fun Process.destroyQuietly(graceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS) {
    runCatching { destroy() }
    if (!isProcessAlive()) {
        return
    }
    if (graceMillis <= 0L) {
        forceDestroyQuietly()
        return
    }
    runCatching {
        forceDestroyExecutor.schedule(
            { if (isProcessAlive()) forceDestroyQuietly() },
            graceMillis,
            TimeUnit.MILLISECONDS,
        )
    }
}

private fun Process.forceDestroyQuietly() {
    val forced =
        runCatching {
            // destroyForcibly() is API 26+. Look it up on Process itself so
            // package-private or private Process subclasses remain accessible,
            // and fall back to destroy() on older Android releases.
            val method = Process::class.java.getMethod("destroyForcibly")
            method.invoke(this)
        }.isSuccess
    if (!forced) {
        runCatching { destroy() }
    }
}

private fun Process.isProcessAlive(): Boolean =
    try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    } catch (_: RuntimeException) {
        true
    }

private val forceDestroyExecutor =
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "rclone-process-destroy").apply { isDaemon = true }
    }

private const val DEFAULT_DESTROY_GRACE_MILLIS = 1000L
