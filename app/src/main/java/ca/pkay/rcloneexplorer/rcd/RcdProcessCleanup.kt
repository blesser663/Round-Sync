package ca.pkay.rcloneexplorer.rcd

import ca.pkay.rcloneexplorer.util.FLog
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

private const val TAG = "RcdProcessCleanup"
private const val DESTROY_ATTEMPTS = 3
private const val DESTROY_ATTEMPT_GRACE_MILLIS = 100L
private const val DESTROY_POLL_INTERVAL_MILLIS = 10L
private val defaultCleanupExecutor: Executor =
    Executors.newSingleThreadExecutor { task ->
        Thread(task, "rcd-process-cleanup").apply { isDaemon = true }
    }

/**
 * Shared registry of RCD daemon processes whose destroy has not completed yet.
 *
 * The registry outlives individual [ca.pkay.rcloneexplorer.RcloneRcd] instances so a replacement
 * daemon cannot be spawned while an earlier child is still running. Each attempt allows a bounded
 * polling grace period for asynchronous reaping before retrying or retaining the process.
 */
internal class RcdProcessCleanup(
    private val attemptGraceMillis: Long = DESTROY_ATTEMPT_GRACE_MILLIS,
    private val pollIntervalMillis: Long = DESTROY_POLL_INTERVAL_MILLIS,
    private val executor: Executor = defaultCleanupExecutor,
) {
    private val lock = Any()
    private val pending = ArrayList<Process>()
    private val active = ArrayList<Process>()

    fun destroyWithRetry(process: Process) {
        if (!acquire(process)) return
        var attempts = 0
        var terminated = false
        try {
            while (attempts < DESTROY_ATTEMPTS && !terminated) {
                attempts++
                runCatching { process.destroy() }
                terminated = awaitTermination(process)
            }
        } finally {
            complete(process, terminated, attempts)
        }
    }

    /**
     * Performs one immediate destroy attempt and defers remaining retries to the cleanup executor.
     */
    fun destroyWithRetryAsync(process: Process) {
        if (!acquire(process)) return
        val attempts = 1
        runCatching { process.destroy() }
        if (isTerminated(process)) {
            complete(process, terminated = true, attempts = attempts)
            return
        }
        synchronized(lock) {
            if (pending.none { it === process }) pending += process
        }
        val scheduled =
            try {
                executor.execute { retryInBackground(process) }
                true
            } catch (e: RejectedExecutionException) {
                FLog.w(TAG, "Unable to schedule RCD cleanup retry", e)
                false
            }
        if (!scheduled) {
            complete(process, terminated = false, attempts = attempts)
        }
    }

    /**
     * Retries retained processes and returns whether none remain pending.
     */
    fun retryPending(): Boolean {
        val snapshot =
            synchronized(lock) {
                pending.filter { candidate -> active.none { it === candidate } }
            }
        snapshot.forEach(::destroyWithRetry)
        return !hasPending()
    }

    /**
     * Schedules retries for retained processes without waiting on the caller thread.
     */
    fun retryPendingAsync() {
        val snapshot =
            synchronized(lock) {
                pending.filter { candidate -> active.none { it === candidate } }
            }
        snapshot.forEach(::destroyWithRetryAsync)
    }

    fun hasPending(): Boolean =
        synchronized(lock) {
            pending.isNotEmpty() || active.isNotEmpty()
        }

    private fun retryInBackground(process: Process) {
        var attempts = 1
        var terminated = false
        try {
            terminated = awaitTermination(process)
            while (attempts < DESTROY_ATTEMPTS && !terminated) {
                attempts++
                runCatching { process.destroy() }
                terminated = awaitTermination(process)
            }
        } finally {
            complete(process, terminated, attempts)
        }
    }

    private fun acquire(process: Process): Boolean =
        synchronized(lock) {
            if (active.any { it === process }) {
                false
            } else {
                active += process
                true
            }
        }

    private fun complete(
        process: Process,
        terminated: Boolean,
        attempts: Int,
    ) {
        synchronized(lock) {
            if (terminated) {
                pending.removeAll { it === process }
            } else if (pending.none { it === process }) {
                pending += process
            }
            active.removeAll { it === process }
        }
        if (!terminated) {
            FLog.w(TAG, "Process still alive after %d destroy attempts", attempts)
        }
    }

    private fun awaitTermination(process: Process): Boolean {
        var terminated = isTerminated(process)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(attemptGraceMillis)
        while (!terminated && System.nanoTime() < deadline) {
            val remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            val sleepMillis = minOf(pollIntervalMillis, maxOf(1L, remainingMillis))
            try {
                Thread.sleep(sleepMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return isTerminated(process)
            }
            terminated = isTerminated(process)
        }
        return terminated
    }

    private fun isTerminated(process: Process): Boolean =
        try {
            process.exitValue()
            true
        } catch (_: IllegalThreadStateException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    companion object {
        val shared = RcdProcessCleanup()
    }
}
