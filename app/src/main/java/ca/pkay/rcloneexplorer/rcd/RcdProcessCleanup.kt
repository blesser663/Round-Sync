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
    private val pending = ArrayList<Process>()

    @Synchronized
    fun destroyWithRetry(process: Process) {
        var attempts = 0
        var terminated = false
        while (attempts < DESTROY_ATTEMPTS && !terminated) {
            attempts++
            runCatching { process.destroy() }
            terminated = awaitTermination(process)
        }
        if (terminated) {
            pending.removeAll { it === process }
        } else {
            if (pending.none { it === process }) pending += process
            FLog.w(TAG, "Process still alive after %d destroy attempts", attempts)
        }
    }

    /**
     * Retries retained processes and returns whether none remain pending.
     */
    @Synchronized
    fun retryPending(): Boolean {
        pending.toList().forEach(::destroyWithRetry)
        return pending.isEmpty()
    }

    @Synchronized
    fun hasPending(): Boolean = pending.isNotEmpty()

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
