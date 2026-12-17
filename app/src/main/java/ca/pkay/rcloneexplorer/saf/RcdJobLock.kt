package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import java.io.FileNotFoundException
import java.io.IOException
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
    private var result: RcloneRcd.JobStatusResponse? = null

    @Volatile
    private var callback: ((RcloneRcd.JobStatusResponse) -> Unit)? = null

    fun await(): Boolean = await(timeoutMillis)

    fun await(waitMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis.coerceAtLeast(0L))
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

    @Throws(IOException::class)
    fun awaitOrThrow(operation: String): RcloneRcd.JobStatusResponse = awaitStatus(operation).requireSuccess(operation)

    private fun awaitStatus(operation: String): RcloneRcd.JobStatusResponse {
        if (!await()) {
            throw IOException("Timed out waiting for rcd job: $operation")
        }
        return synchronized(monitor) { result }
            ?: throw IOException("Rcd job finished without status: $operation")
    }

    private fun RcloneRcd.JobStatusResponse.requireSuccess(operation: String): RcloneRcd.JobStatusResponse {
        if (!success) {
            val error = error?.takeIf { it.isNotBlank() }
            throw FileNotFoundException(error ?: "Rcd job failed: $operation")
        }
        return this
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
                result = status
                completed = true
                monitor.notifyAll()
            }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5000L
    }
}

/**
 * Thrown when a mutation job did not reach a terminal state within the bounded wait and
 * reconciliation windows. A later completion may still mutate the remote, so callers
 * must not treat this failure as a safely retryable no-op.
 */
internal class RcdJobPendingException(
    val operation: String,
    val jobId: Int?,
    val stopRequested: Boolean,
) : IOException(
        "Timed out waiting for rcd job: $operation (still running; jobId=$jobId, " +
            "stopRequested=$stopRequested; job may still complete and is not safely retryable)",
    ) {
    val retryable: Boolean = false
    val mayStillComplete: Boolean = true
}
