package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog
import java.util.concurrent.TimeUnit

private const val TAG = "VirtualContentProvider"
private const val STATUS_POLL_INTERVAL_MS = 100L

/** Awaits asynchronous rcd jobs with bounded reconciliation and interruption handling. */
internal class ProviderJobWaiter(
    private val jobStatusProbe: RcdJobStatusProbe,
    private val reconcileTimeoutMillis: Long,
    private val stopWaitMillis: Long,
) {
    fun awaitJob(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        operation: String,
    ): RcloneRcd.JobStatusResponse =
        try {
            awaitJobInternal(lock, client, jobId, handler, operation)
        } catch (e: IllegalStateException) {
            if (Thread.currentThread().isInterrupted || e.cause is InterruptedException) {
                stopJobForInterruption(client, jobId)
            }
            throw e
        }

    @Suppress("ReturnCount")
    private fun awaitJobInternal(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        operation: String,
    ): RcloneRcd.JobStatusResponse {
        if (lock.await()) {
            return lock.awaitOrThrow(operation)
        }
        if (reconcileTerminal(lock, client, jobId, handler, reconcileTimeoutMillis)) {
            return lock.awaitOrThrow(operation)
        }
        var stopRequested = false
        if (jobId != null) {
            stopRequested =
                try {
                    client.stopJob(jobId)
                } catch (e: RcloneRcd.RcdOpException) {
                    FLog.w(TAG, "stopJob failed for %d: %s", jobId, e.getError())
                    false
                }
            if (reconcileTerminal(lock, client, jobId, handler, stopWaitMillis)) {
                return lock.awaitOrThrow(operation)
            }
        }
        throw RcdJobPendingException(operation, jobId, stopRequested)
    }

    @Suppress("NestedBlockDepth", "ReturnCount", "SwallowedException")
    private fun reconcileTerminal(
        lock: RcdJobLock,
        client: ProviderRcdClient,
        jobId: Int?,
        handler: RcloneRcd.JobStatusHandler,
        timeoutMillis: Long,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis.coerceAtLeast(0L))
        var statusSubmitted = false
        while (true) {
            if (lock.await(0)) return true
            if (statusSubmitted) return lock.await(0)
            if (jobId != null) {
                val terminalStatus =
                    when (val lookup = jobStatusProbe.lookup(client, jobId)) {
                        is JobStatusLookup.Status -> lookup.status.takeIf { it.finished }
                        is JobStatusLookup.TerminalFailure -> lookup.status
                        JobStatusLookup.TransientFailure -> null
                    }
                if (terminalStatus != null) {
                    statusSubmitted = true
                    handler.handleJobStatus(terminalStatus)
                    if (lock.await(0)) return true
                }
            }
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0) return lock.await(0)
            val sliceMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, STATUS_POLL_INTERVAL_MS)
            if (lock.await(sliceMillis)) return true
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun stopJobForInterruption(
        client: ProviderRcdClient,
        jobId: Int?,
    ) {
        if (jobId == null) return
        val interrupted = Thread.interrupted()
        try {
            client.stopJob(jobId)
        } catch (e: Exception) {
            runCatching { FLog.w(TAG, "stopJob failed after interruption for %d: %s", jobId, e.message) }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
