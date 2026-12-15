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
import java.util.Collections
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "RcloneRcd"

/**
 * Tracks asynchronous rcd jobs and dispatches completion callbacks and status snapshots
 * on the main thread.
 */
internal class RcdJobMonitor(
    private val fetchStatus: (Int) -> RcloneRcd.JobStatusResponse,
    private val jobsUpdateHandler: RcloneRcd.JobsUpdateHandler?,
    private val monitorDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val dispatch: (Runnable) -> Unit = DEFAULT_DISPATCH,
) {
    private val pendingJobs: BlockingQueue<Int> = LinkedBlockingQueue()
    private val activeJobs: MutableSet<Int> =
        Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
    private val jobsHandlers = SparseArray<RcloneRcd.JobStatusHandler>()
    private val lastStatus = SparseArray<RcloneRcd.JobStatusResponse>()
    private var monitorScope: CoroutineScope? = null
    private var monitorJob: Job? = null
    private val monitorGeneration = AtomicLong(0L)

    @Synchronized
    fun start(pollDelayMillis: Long = 1000L) {
        if (monitorJob?.isActive == true) return
        val generation = monitorGeneration.incrementAndGet()
        val scope = CoroutineScope(SupervisorJob() + monitorDispatcher)
        monitorScope = scope
        monitorJob =
            scope.launch {
                while (isActive) {
                    monitorPendingJobs(generation)
                    delay(pollDelayMillis)
                }
            }
    }

    @Synchronized
    fun stop() {
        monitorGeneration.incrementAndGet()
        monitorJob?.cancel()
        monitorJob = null
        monitorScope?.cancel()
        monitorScope = null
        pendingJobs.clear()
        activeJobs.clear()
        jobsHandlers.clear()
        lastStatus.clear()
    }

    fun register(
        jobId: Int,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        jobsHandlers.append(jobId, handler)
        activeJobs.add(jobId)
        pendingJobs.add(jobId)
    }

    fun hasPendingJobs(): Boolean = activeJobs.isNotEmpty() || pendingJobs.isNotEmpty()

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun monitorPendingJobs() {
        monitorPendingJobs(monitorGeneration.get())
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun monitorPendingJobs(generation: Long) {
        // Suspend until a job arrives without blocking a dedicated thread.
        FLog.v(TAG, "pendingRcloneJobs: waiting for new job")
        val firstJobId =
            try {
                runInterruptible { pendingJobs.take() }
            } catch (e: InterruptedException) {
                FLog.d(TAG, "pendingRcloneJobs: interrupted, exiting")
                return
            }
        if (generation != monitorGeneration.get()) return
        pendingJobs.add(firstJobId)
        FLog.v(TAG, "pendingRcloneJobs: checking status")
        val pending = ArrayList<Int>()
        try {
            while (null != pendingJobs.peek()) {
                currentCoroutineContext().ensureActive()
                if (generation != monitorGeneration.get()) break
                val jobId = pendingJobs.remove()
                FLog.v(TAG, "checking job: $jobId")
                pollJob(jobId, pending, generation)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            FLog.e(TAG, "pendingRcloneJobs: monitor error", e)
        } finally {
            if (generation == monitorGeneration.get()) {
                pendingJobs.addAll(pending)
            }
        }
        if (generation == monitorGeneration.get()) {
            val handler = jobsUpdateHandler
            if (null != handler) {
                dispatch(Runnable { handler.onRcdJobsUpdate(lastStatus) })
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "ReturnCount")
    private fun pollJob(
        jobId: Int,
        pending: MutableList<Int>,
        generation: Long,
    ) {
        val response =
            try {
                fetchStatus(jobId)
            } catch (e: RcloneRcd.RcdOpException) {
                if (generation != monitorGeneration.get()) return
                FLog.e(TAG, "job error: ", e)
                if ("job not found" == e.getError()) {
                    activeJobs.remove(jobId)
                } else {
                    pending.add(jobId)
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                if (generation != monitorGeneration.get()) return
                FLog.e(TAG, "permanent job error, dropping job: ", e)
                activeJobs.remove(jobId)
                return
            }
        if (generation != monitorGeneration.get()) return
        lastStatus.put(jobId, response)
        if (response.finished) {
            activeJobs.remove(jobId)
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
