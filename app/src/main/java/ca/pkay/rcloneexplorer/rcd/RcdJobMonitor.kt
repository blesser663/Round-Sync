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
    private val stateLock = Any()
    private val jobsHandlers = SparseArray<RcloneRcd.JobStatusHandler>()
    private val lastStatus = SparseArray<RcloneRcd.JobStatusResponse>()
    private var monitorScope: CoroutineScope? = null
    private var monitorJob: Job? = null
    private val monitorGeneration = AtomicLong(0L)

    @Synchronized
    fun start(pollDelayMillis: Long = 1000L) {
        if (monitorJob?.isActive == true) return
        val generation = synchronized(stateLock) { monitorGeneration.incrementAndGet() }
        val scope = CoroutineScope(SupervisorJob() + monitorDispatcher)
        val job =
            scope.launch {
                while (isActive) {
                    monitorPendingJobs(generation)
                    delay(pollDelayMillis)
                }
            }
        synchronized(stateLock) {
            monitorScope = scope
            monitorJob = job
        }
    }

    @Synchronized
    fun stop() {
        var job: Job? = null
        var scope: CoroutineScope? = null
        synchronized(stateLock) {
            monitorGeneration.incrementAndGet()
            job = monitorJob
            scope = monitorScope
            monitorJob = null
            monitorScope = null
            pendingJobs.clear()
            activeJobs.clear()
            jobsHandlers.clear()
            lastStatus.clear()
        }
        job?.cancel()
        scope?.cancel()
    }

    fun register(
        jobId: Int,
        handler: RcloneRcd.JobStatusHandler,
    ) {
        synchronized(stateLock) {
            jobsHandlers.put(jobId, handler)
            activeJobs.add(jobId)
            pendingJobs.add(jobId)
        }
    }

    fun hasPendingJobs(): Boolean =
        synchronized(stateLock) {
            activeJobs.isNotEmpty() || pendingJobs.isNotEmpty()
        }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun monitorPendingJobs() {
        val generation = synchronized(stateLock) { monitorGeneration.get() }
        monitorPendingJobs(generation)
    }

    @Suppress("TooGenericExceptionCaught", "ReturnCount")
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
        val accepted =
            synchronized(stateLock) {
                if (generation == monitorGeneration.get()) {
                    pendingJobs.add(firstJobId)
                    true
                } else {
                    false
                }
            }
        if (!accepted) return
        FLog.v(TAG, "pendingRcloneJobs: checking status")
        val pending = ArrayList<Int>()
        try {
            while (pendingJobs.peek() != null) {
                currentCoroutineContext().ensureActive()
                val jobId =
                    synchronized(stateLock) {
                        if (generation == monitorGeneration.get()) pendingJobs.poll() else null
                    } ?: break
                FLog.v(TAG, "checking job: $jobId")
                pollJob(jobId, pending, generation)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            FLog.e(TAG, "pendingRcloneJobs: monitor error", e)
        } finally {
            synchronized(stateLock) {
                if (generation == monitorGeneration.get()) {
                    pendingJobs.addAll(pending)
                }
            }
        }
        val update =
            synchronized(stateLock) {
                if (generation == monitorGeneration.get()) {
                    jobsUpdateHandler?.let { handler -> handler to snapshotStatusesLocked() }
                } else {
                    null
                }
            }
        if (null != update) {
            val (handler, statuses) = update
            dispatch(
                Runnable {
                    if (generation == monitorGeneration.get()) {
                        handler.onRcdJobsUpdate(statuses)
                    }
                },
            )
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
                    completeJobWithError(jobId, e.getError(), generation)
                } else {
                    synchronized(stateLock) {
                        if (generation == monitorGeneration.get()) pending.add(jobId)
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                if (generation != monitorGeneration.get()) return
                FLog.e(TAG, "permanent job error, dropping job: ", e)
                completeJobWithError(jobId, e.message ?: e.javaClass.simpleName, generation)
                return
            }
        var finished = false
        var handler: RcloneRcd.JobStatusHandler? = null
        synchronized(stateLock) {
            if (generation != monitorGeneration.get()) return
            lastStatus.put(jobId, response)
            if (response.finished) {
                activeJobs.remove(jobId)
                handler = jobsHandlers.get(jobId)
                if (handler != null) jobsHandlers.remove(jobId)
                finished = true
            } else {
                pending.add(jobId)
            }
        }
        if (!finished) {
            FLog.v(TAG, "job running: $jobId")
            return
        }
        val finishedHandler = handler
        if (null != finishedHandler) {
            FLog.v(TAG, "job finished: $jobId")
            dispatchHandler(finishedHandler, response, generation)
        }
    }

    private fun completeJobWithError(
        jobId: Int,
        errorMessage: String?,
        generation: Long,
    ) {
        val failure =
            RcloneRcd.JobStatusResponse().apply {
                id = jobId
                finished = true
                success = false
                error = errorMessage
                endTime = System.currentTimeMillis()
            }
        var handler: RcloneRcd.JobStatusHandler? = null
        synchronized(stateLock) {
            if (generation != monitorGeneration.get()) return
            activeJobs.remove(jobId)
            lastStatus.put(jobId, failure)
            handler = jobsHandlers.get(jobId)
            if (handler != null) jobsHandlers.remove(jobId)
        }
        val failedHandler = handler
        if (null != failedHandler) {
            FLog.v(TAG, "job failed: $jobId error=%s", errorMessage)
            dispatchHandler(failedHandler, failure, generation)
        }
    }

    private fun snapshotStatusesLocked(): SparseArray<RcloneRcd.JobStatusResponse> {
        val snapshot = SparseArray<RcloneRcd.JobStatusResponse>(lastStatus.size())
        for (i in 0 until lastStatus.size()) {
            snapshot.put(lastStatus.keyAt(i), copyStatus(lastStatus.valueAt(i)))
        }
        return snapshot
    }

    private fun copyStatus(source: RcloneRcd.JobStatusResponse): RcloneRcd.JobStatusResponse =
        RcloneRcd.JobStatusResponse().apply {
            id = source.id
            finished = source.finished
            success = source.success
            startTime = source.startTime
            endTime = source.endTime
            error = source.error
            output = source.output
            progress = source.progress
        }

    private fun dispatchHandler(
        handler: RcloneRcd.JobStatusHandler,
        response: RcloneRcd.JobStatusResponse,
        generation: Long,
    ) {
        val snapshot = copyStatus(response)
        dispatch(
            Runnable {
                if (generation == monitorGeneration.get()) {
                    handler.handleJobStatus(snapshot)
                }
            },
        )
    }

    private companion object {
        private val DEFAULT_DISPATCH: (Runnable) -> Unit = { runnable ->
            Handler(Looper.getMainLooper()).post(runnable)
        }
    }
}
