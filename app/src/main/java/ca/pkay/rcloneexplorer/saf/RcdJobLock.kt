package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Blocks provider threads until an asynchronous rcd job completion callback arrives.
 * The timeout mirrors the legacy provider behaviour so SAF clients fail fast instead
 * of hanging indefinitely while the job continues in rcd.
 */
internal class RcdJobLock(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MS,
) {
    private val monitor = Object()
    private val claimed = AtomicBoolean(false)
    private var completed = false

    @Volatile
    private var callback: ((RcloneRcd.JobStatusResponse) -> Unit)? = null

    fun await(): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        synchronized(monitor) {
            while (!completed) {
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0) return completed
                try {
                    monitor.wait(
                        TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1),
                        (remainingNanos % 1_000_000L).toInt(),
                    )
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IllegalStateException("Interrupted while awaiting rcd job", e)
                }
            }
            return true
        }
    }

    fun listener(onFinish: (RcloneRcd.JobStatusResponse) -> Unit): RcloneRcd.JobStatusHandler {
        callback = onFinish
        return RcloneRcd.JobStatusHandler { status -> complete(status) }
    }

    private fun complete(status: RcloneRcd.JobStatusResponse) {
        if (!claimed.compareAndSet(false, true)) return
        try {
            callback?.invoke(status)
        } finally {
            synchronized(monitor) {
                completed = true
                monitor.notifyAll()
            }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5000L
    }
}
