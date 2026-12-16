package ca.pkay.rcloneexplorer.rcd

import ca.pkay.rcloneexplorer.util.FLog
import java.util.concurrent.TimeUnit

private const val TAG = "RcdProcessCleanup"
private const val DESTROY_ATTEMPTS = 3
private const val DESTROY_ATTEMPT_GRACE_MILLIS = 100L
private const val DESTROY_POLL_INTERVAL_MILLIS = 10L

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
) {
    private val lock = Any()
    private val pending = ArrayList<Process>()
    private val active = ArrayList<Process>()

    fun destroyWithRetry(process: Process) {
        val acquired =
            synchronized(lock) {
                if (active.any { it === process }) {
                    false
                } else {
                    active += process
                    true
                }
            }
        if (!acquired) return
        try {
            var attempts = 0
            var terminated = false
            while (attempts < DESTROY_ATTEMPTS && !terminated) {
                attempts++
                runCatching { process.destroy() }
                terminated = awaitTermination(process)
            }
            synchronized(lock) {
                if (terminated) {
                    pending.removeAll { it === process }
                } else if (pending.none { it === process }) {
                    pending += process
                }
            }
            if (!terminated) {
                FLog.w(TAG, "Process still alive after %d destroy attempts", attempts)
            }
        } finally {
            synchronized(lock) {
                active.removeAll { it === process }
            }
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

    fun hasPending(): Boolean =
        synchronized(lock) {
            pending.isNotEmpty() || active.isNotEmpty()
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
