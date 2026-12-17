@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.workmanager

import android.system.Os
import android.system.OsConstants
import ca.pkay.rcloneexplorer.process.GracefullyDestroyableProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Destroys [process] when the worker coroutine is cancelled so blocking stream
 * reads and waitFor calls can return and clean up. Cancellation waits off the
 * main dispatcher for the process to exit within the bounded grace/escalation
 * window before returning. Because that wait is bounded, cleanup is best effort:
 * [onCleanupResult] receives `true` only when the child was observed to exit,
 * and `false` when it is still alive after the deadline. Callers must not treat
 * `false` as permission to start overlapping work against the same task.
 */
@Suppress("LongParameterList")
internal suspend fun <T> watchProcess(
    process: Process,
    destroyGraceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS,
    forceKiller: ProcessForceKiller = defaultForceKiller,
    forceWaitMillis: Long = FORCE_DESTROY_WAIT_MILLIS,
    onCleanupResult: (exited: Boolean) -> Unit = {},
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
                    withContext(NonCancellable) {
                        val exited =
                            process.destroyAndAwaitQuietly(
                                graceMillis = destroyGraceMillis,
                                forceWaitMillis = forceWaitMillis,
                                forceKiller = forceKiller,
                            )
                        runCatching { onCleanupResult(exited) }
                    }
                }
            }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

/**
 * Sends a graceful termination signal and escalates to a forced kill if the
 * child is still running after [graceMillis]. Graceful first gives rclone time
 * to release bisync locks; escalation prevents an unresponsive child from
 * pinning a worker forever. Use this fire-and-forget form from non-suspending
 * callbacks (for example connectivity receivers); worker cleanup must await
 * exit with [destroyAndAwaitQuietly].
 */
internal fun Process.destroyQuietly(
    graceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS,
    forceKiller: ProcessForceKiller = defaultForceKiller,
) {
    requestGracefulDestroy()
    if (!isProcessAlive()) {
        return
    }
    if (graceMillis <= 0L) {
        forceDestroyQuietly(forceKiller)
        return
    }
    runCatching {
        forceDestroyExecutor.schedule(
            { if (isProcessAlive()) forceDestroyQuietly(forceKiller) },
            graceMillis,
            TimeUnit.MILLISECONDS,
        )
    }
}

/**
 * Gracefully destroys [process], waits off the main thread for it to exit during
 * [graceMillis], then force-kills it and waits up to [forceWaitMillis]. The wait
 * is bounded so a pathological unkillable child cannot hang cleanup.
 *
 * @return `true` only when the child was observed to have exited within the
 * bounded wait; `false` when it is still alive after [graceMillis] and
 * [forceWaitMillis]. A `false` result must be treated as failed cleanup by
 * callers that require the previous child to be gone before starting another
 * run for the same task.
 */
internal suspend fun Process.destroyAndAwaitQuietly(
    graceMillis: Long = DEFAULT_DESTROY_GRACE_MILLIS,
    forceWaitMillis: Long = FORCE_DESTROY_WAIT_MILLIS,
    forceKiller: ProcessForceKiller = defaultForceKiller,
): Boolean =
    withContext(NonCancellable + Dispatchers.IO) {
        requestGracefulDestroy()
        if (awaitExit(graceMillis)) {
            return@withContext true
        }
        if (isProcessAlive()) {
            forceDestroyQuietly(forceKiller)
        }
        val exited = awaitExit(forceWaitMillis)
        if (!exited) {
            closeProcessStreamsQuietly(this@destroyAndAwaitQuietly)
        }
        exited
    }

/**
 * Waits for the child to exit without blocking the coroutine thread. Unlike a
 * blocking [Process.waitFor], cancellation remains observable even when a child
 * ignores termination signals and stays alive after the watcher's bounded
 * cleanup deadline.
 */
internal suspend fun Process.awaitExitCode(): Int {
    while (true) {
        exitCodeIfExited()?.let { return it }
        try {
            currentCoroutineContext().ensureActive()
            delay(PROCESS_WAIT_POLL_MILLIS)
        } catch (error: CancellationException) {
            // If the child completed just as cancellation arrived, preserve its
            // real exit status so a successful run is not discarded.
            exitCodeIfExited()?.let { return it }
            throw error
        }
    }
}

private fun Process.exitCodeIfExited(): Int? =
    try {
        exitValue()
    } catch (_: IllegalThreadStateException) {
        null
    } catch (_: RuntimeException) {
        null
    }

private fun Process.requestGracefulDestroy() {
    runCatching {
        if (this is GracefullyDestroyableProcess) {
            destroyGracefully()
        } else {
            destroy()
        }
    }
}

internal fun closeProcessStreamsQuietly(process: Process) {
    runCatching { process.outputStream.close() }
    runCatching { process.inputStream.close() }
    runCatching { process.errorStream.close() }
}

private suspend fun Process.awaitExit(timeoutMillis: Long): Boolean {
    if (isProcessAlive() && timeoutMillis > 0L) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (isProcessAlive()) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) {
                break
            }
            val remainingMillis = maxOf(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos))
            delay(minOf(PROCESS_POLL_MILLIS, remainingMillis))
        }
    }
    return !isProcessAlive()
}

private fun Process.forceDestroyQuietly(forceKiller: ProcessForceKiller): Boolean =
    runCatching { forceKiller.forceKill(this) }.getOrElse {
        runCatching { destroy() }
        false
    }

/**
 * Forces termination of an Android child process.
 *
 * Android's `java.lang.Process.destroyForcibly()` default implementation only
 * calls `destroy()` and returns this; the UNIX process implementation does not
 * override it with SIGKILL. Reflection therefore appears to succeed while still
 * sending only SIGTERM. Extract the child PID and send SIGKILL through the
 * public [Os.kill] API (available since API 21). If the PID cannot be obtained
 * or SIGKILL delivery fails, fall back to `destroyForcibly()` where the
 * runtime implements it, then to `destroy()`. The return value is true only
 * when SIGKILL was actually delivered; fallback calls may still send SIGTERM
 * and therefore report false. Processes already observed as exited are not
 * signaled so a reused PID cannot be targeted.
 */
internal class ProcessForceKiller(
    private val pidExtractor: (Process) -> Int? = ::extractProcessPid,
    private val sigkillSender: (Int) -> Boolean = ::sendSigkill,
    private val destroyForciblyInvoker: (Process) -> Boolean = ::invokeDestroyForcibly,
    private val destroyInvoker: (Process) -> Unit = { process -> runCatching { process.destroy() } },
    private val livenessChecker: (Process) -> Boolean = { process -> process.isProcessAlive() },
) {
    @Suppress("ReturnCount")
    fun forceKill(process: Process): Boolean {
        if (!runCatching { livenessChecker(process) }.getOrDefault(false)) {
            return false
        }
        val pid = runCatching { pidExtractor(process) }.getOrNull()
        val killedBySignal =
            pid != null &&
                pid > 0 &&
                runCatching { sigkillSender(pid) }.getOrDefault(false)
        if (killedBySignal) {
            return true
        }
        if (!runCatching { destroyForciblyInvoker(process) }.getOrDefault(false)) {
            runCatching { destroyInvoker(process) }
        }
        return false
    }
}

internal fun extractProcessPid(process: Process): Int? {
    val fromMethod =
        runCatching {
            val method = process.javaClass.getMethod("pid")
            (method.invoke(process) as? Number)?.toInt()?.takeIf { it > 0 }
        }.getOrNull()
    val fromField = if (fromMethod == null) extractPidField(process) else null
    val fromString =
        if (fromMethod == null && fromField == null) {
            val rendered = runCatching { process.toString() }.getOrDefault("")
            val match = PID_PATTERN.find(rendered)
            val pidText = match?.groupValues?.getOrNull(1)
            pidText?.toIntOrNull()?.takeIf { it > 0 }
        } else {
            null
        }
    return fromMethod ?: fromField ?: fromString
}

private fun extractPidField(process: Process): Int? {
    var type: Class<*>? = process.javaClass
    var pid: Int? = null
    while (type != null && type != Process::class.java && pid == null) {
        pid =
            runCatching {
                val field = type.getDeclaredField("pid")
                field.isAccessible = true
                (field.get(process) as? Number)?.toInt()?.takeIf { it > 0 }
            }.getOrNull()
        type = type.superclass
    }
    return pid
}

internal fun sendSigkill(pid: Int): Boolean =
    runCatching {
        Os.kill(pid, OsConstants.SIGKILL)
        true
    }.getOrDefault(false)

private fun invokeDestroyForcibly(process: Process): Boolean =
    runCatching {
        // destroyForcibly() is API 26+. Look it up on Process itself so
        // package-private or private Process subclasses remain accessible.
        val method = Process::class.java.getMethod("destroyForcibly")
        method.invoke(process) != null
    }.getOrDefault(false)

internal fun Process.isProcessAlive(): Boolean =
    try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    } catch (_: RuntimeException) {
        true
    }

internal val defaultForceKiller = ProcessForceKiller()

private val forceDestroyExecutor =
    Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "rclone-process-destroy").apply { isDaemon = true }
    }

private val PID_PATTERN = Regex("""\bpid=(\d+)""")

internal const val DEFAULT_DESTROY_GRACE_MILLIS = 1000L
internal const val FORCE_DESTROY_WAIT_MILLIS = 500L
internal const val PROCESS_POLL_MILLIS = 10L
internal const val PROCESS_WAIT_POLL_MILLIS = 50L
