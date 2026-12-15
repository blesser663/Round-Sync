package ca.pkay.rcloneexplorer.rcd

import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue

private const val TAG = "RcloneRcd"

/**
 * Tracks asynchronous rcd jobs and dispatches completion callbacks and status snapshots
 * on the main thread.
 */
internal class RcdJobMonitor(
    private val fetchStatus: (Int) -> RcloneRcd.JobStatusResponse,
    private val jobsUpdateHandler: RcloneRcd.JobsUpdateHandler?,
    monitorDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val dispatch: (Runnable) -> Unit = DEFAULT_DISPATCH,
) {
    private val pendingJobs: BlockingQueue<Int> = LinkedBlockingQueue()
    private val jobsHandlers = SparseArray<RcloneRcd.JobStatusHandler>()
    private val lastStatus = SparseArray<RcloneRcd.JobStatusResponse>()
    private val monitorScope = CoroutineScope(SupervisorJob() + monitorDispatcher)
    private var monitorJob: Job? = null

    fun start(pollDelayMillis: Long = 1000L) {
        monitorJob =
            monitorScope.launch {
                while (isActive) {
                    monitorPendingJobs()
                    delay(pollDelayMillis)
                }
            }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorScope.cancel()
    }

    fun register(
        jobId: Int,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        jobsHandlers.append(jobId, handler)
        pendingJobs.add(jobId)
    }

    fun hasPendingJobs(): Boolean = pendingJobs.size > 0

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun monitorPendingJobs() {
        // Suspend until a job arrives without blocking a dedicated thread.
        FLog.v(TAG, "pendingRcloneJobs: waiting for new job")
        val firstJobId =
            try {
                runInterruptible { pendingJobs.take() }
            } catch (e: InterruptedException) {
                FLog.d(TAG, "pendingRcloneJobs: interrupted, exiting")
                return
            }
        pendingJobs.add(firstJobId)
        FLog.v(TAG, "pendingRcloneJobs: checking status")
        val pending = ArrayList<Int>()
        try {
            while (null != pendingJobs.peek()) {
                currentCoroutineContext().ensureActive()
                val jobId = pendingJobs.remove()
                FLog.v(TAG, "checking job: $jobId")
                pollJob(jobId, pending)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            FLog.e(TAG, "pendingRcloneJobs: monitor error", e)
        } finally {
            pendingJobs.addAll(pending)
        }
        val handler = jobsUpdateHandler
        if (null != handler) {
            dispatch(Runnable { handler.onRcdJobsUpdate(lastStatus) })
        }
    }

    private fun pollJob(
        jobId: Int,
        pending: MutableList<Int>,
    ) {
        val response =
            try {
                fetchStatus(jobId).also { lastStatus.put(jobId, it) }
            } catch (e: RcloneRcd.RcdOpException) {
                FLog.e(TAG, "job error: ", e)
                if ("job not found" != e.getError()) {
                    pending.add(jobId)
                }
                return
            }
        if (response.finished) {
            val handler = jobsHandlers.get(jobId)
            if (null != handler) {
                FLog.v(TAG, "job finished: $jobId")
                dispatchHandler(handler, response)
            }
        } else {
            FLog.v(TAG, "job running: $jobId")
            pending.add(jobId)
        }
    }

    private fun dispatchHandler(
        handler: RcloneRcd.JobStatusHandler,
        response: RcloneRcd.JobStatusResponse,
    ) {
        dispatch(Runnable { handler.handleJobStatus(response) })
    }

    private companion object {
        private val DEFAULT_DISPATCH: (Runnable) -> Unit = { runnable ->
            Handler(Looper.getMainLooper()).post(runnable)
        }
    }
}
