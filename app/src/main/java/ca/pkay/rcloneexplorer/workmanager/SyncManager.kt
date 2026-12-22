package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.appContainer
import com.google.common.util.concurrent.ListenableFuture
import java.util.Random
import java.util.UUID

/**
 * Synchronous leaf gate shared by sync enqueueing and the post-import
 * generation-commit/cancel step. Lock order is always
 * `ConfigurationGenerationGate` (coroutine) -> this gate (Java monitor), never
 * the reverse, so callers already holding the coroutine gate cannot deadlock.
 */
internal object SyncWorkEnqueueGate {
    private val monitor = Any()

    fun <T> withLock(block: () -> T): T = synchronized(monitor) { block() }
}

class SyncManager(
    private var mContext: Context,
) {
    internal var workEnqueuer: (WorkRequest) -> ListenableFuture<*>? = { request ->
        WorkManager.getInstance(mContext).enqueue(request).result
    }
    internal var cancelAllWork: () -> Unit = {
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(SyncWorkPolicy.workerTag())
    }
    internal var generationProvider: () -> Long = {
        ConfigurationGeneration.current(mContext)
    }
    internal var beforeEnqueueForTest: ((Long) -> Unit)? = null

    fun queue(trigger: Trigger) {
        if (!trigger.isEnabled) return
        queue(trigger.triggerTarget)
    }

    fun queue(task: Task) {
        queue(task.id)
    }

    /**
     * Enqueues a manually reviewed transfer bound to its approved settings.
     * Returns false if an import replaced the configuration during review.
     * Scheduled runs, follow-ups and legacy callers keep using [queue].
     */
    @Suppress("TooGenericExceptionCaught")
    internal fun queueReviewed(
        task: Task,
        approval: ManualTransferApproval,
        reviewedGeneration: Long,
    ): Boolean =
        SyncWorkEnqueueGate.withLock {
            val generation = generationProvider()
            if (reviewedGeneration != generation) return@withLock false
            val requestId = UUID.randomUUID().toString()
            val statusStore = ManualRunStatusStore.get(mContext)
            val queuedStatus =
                ManualRunStatus(
                    requestId = requestId,
                    taskId = task.id,
                    phase = ManualRunPhase.QUEUED,
                )
            statusStore.put(queuedStatus)
            try {
                require(approval.taskId == task.id) { "Approval does not match task ${task.id}" }
                val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()
                val data =
                    Data
                        .Builder()
                        .putLong(SyncWorker.TASK_ID, task.id)
                        .putLong(SyncWorker.CONFIG_GENERATION, generation)
                        .putString(ManualTransferApproval.INPUT_KEY, approval.encode())
                        .putString(SyncWorker.MANUAL_REQUEST_ID, requestId)
                        .build()
                uploadWorkRequest.setInputData(data)
                SyncWorkPolicy.tagsFor(task.id).forEach(uploadWorkRequest::addTag)
                beforeEnqueueForTest?.invoke(generation)
                // Every request gets its own WorkManager ID so overlapping manual, scheduled and
                // followup runs are not dropped and a failed run cannot poison later runs.
                // Same-task runs are serialized inside SyncWorker while they execute.
                workEnqueuer(uploadWorkRequest.build())?.let { result ->
                    observeEnqueue(result, statusStore, queuedStatus)
                }
                true
            } catch (e: RuntimeException) {
                statusStore.updateIfCurrent(
                    queuedStatus.copy(
                        phase = ManualRunPhase.TERMINAL,
                        outcome = ManualRunOutcome.ENQUEUE_FAILED,
                        reason = ManualRunStatus.REPORTED_INLINE,
                    ),
                )
                throw e
            }
        }

    fun queueScheduled(task: Task) {
        val requiresNetwork = WorkerConnectivity.requiresNetwork(task.remoteType)
        val wifiOnly =
            task.wifionly ||
                mContext
                    .appContainer
                    .settingsStore
                    .current()
                    .wifiOnlyTransfers
        val network =
            when {
                !requiresNetwork -> null
                wifiOnly -> NetworkType.UNMETERED
                else -> NetworkType.CONNECTED
            }
        enqueue(task.id, network)
    }

    fun queue(taskID: Long) = enqueue(taskID, null)

    /**
     * Enqueues a follow-up task while carrying the IDs that already ran in
     * this chain so stale legacy cycles cannot execute a task twice.
     */
    fun queueFollowup(
        taskID: Long,
        executedChain: List<Long>,
    ) = enqueue(taskID, null, executedChain)

    private fun enqueue(
        taskID: Long,
        network: NetworkType?,
        executedChain: List<Long> = emptyList(),
    ) {
        SyncWorkEnqueueGate.withLock {
            val generation = generationProvider()
            val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

            val data = Data.Builder()
            data.putLong(SyncWorker.TASK_ID, taskID)
            if (executedChain.isNotEmpty()) {
                data.putLongArray(SyncWorker.FOLLOWUP_CHAIN, executedChain.toLongArray())
            }
            data.putLong(SyncWorker.CONFIG_GENERATION, generation)

            uploadWorkRequest.setInputData(data.build())
            SyncWorkPolicy.tagsFor(taskID).forEach(uploadWorkRequest::addTag)
            if (network != null) {
                uploadWorkRequest.setConstraints(
                    Constraints.Builder().setRequiredNetworkType(network).build(),
                )
            }
            beforeEnqueueForTest?.invoke(generation)
            // Every request gets its own WorkManager ID so overlapping manual, scheduled and
            // followup runs are not dropped and a failed run cannot poison later runs.
            // Same-task runs are serialized inside SyncWorker while they execute.
            workEnqueuer(uploadWorkRequest.build())
        }
    }

    fun queueEphemeral(task: Task) {
        SyncWorkEnqueueGate.withLock {
            task.id = Random().nextLong()
            val generation = generationProvider()
            val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

            val data = Data.Builder()
            data.putString(SyncWorker.TASK_EPHEMERAL, task.asJSON().toString())
            data.putLong(SyncWorker.CONFIG_GENERATION, generation)

            uploadWorkRequest.setInputData(data.build())
            SyncWorkPolicy.tagsFor(task.id).forEach(uploadWorkRequest::addTag)
            beforeEnqueueForTest?.invoke(generation)
            workEnqueuer(uploadWorkRequest.build())
        }
    }

    fun cancel() {
        SyncWorkEnqueueGate.withLock {
            cancelAllWork()
        }
    }

    fun cancel(tag: String) {
        if (tag.isBlank()) return
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(tag)
    }
}

private fun observeEnqueue(
    result: ListenableFuture<*>,
    store: ManualRunStatusStore,
    queued: ManualRunStatus,
) {
    // The listener runs only after completion, so get() cannot block waiting for WorkManager.
    result.addListener(
        {
            runCatching { result.get() }.onFailure {
                store.updateIfCurrent(
                    queued.copy(phase = ManualRunPhase.TERMINAL, outcome = ManualRunOutcome.ENQUEUE_FAILED),
                )
            }
        },
        { it.run() },
    )
}

/**
 * WorkManager metadata for sync requests. Requests are independent and are
 * serialized per task by [SyncExecutionGate] while running, so queued runs are
 * never lost when a previous run fails, is cancelled or references a deleted task.
 */
internal object SyncWorkPolicy {
    fun taskTag(taskID: Long): String = taskID.toString()

    fun workerTag(): String = SyncWorker::class.java.name

    fun tagsFor(taskID: Long): List<String> = listOf(taskTag(taskID), workerTag())
}
