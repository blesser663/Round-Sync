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
import java.util.Random

class SyncManager(
    private var mContext: Context,
) {
    fun queue(trigger: Trigger) {
        if (!trigger.isEnabled) return
        queue(trigger.triggerTarget)
    }

    fun queue(task: Task) {
        queue(task.id)
    }

    fun queueScheduled(task: Task) {
        enqueue(task.id, if (task.wifionly) NetworkType.UNMETERED else NetworkType.CONNECTED)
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
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putLong(SyncWorker.TASK_ID, taskID)
        if (executedChain.isNotEmpty()) {
            data.putLongArray(SyncWorker.FOLLOWUP_CHAIN, executedChain.toLongArray())
        }
        data.putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(mContext))

        uploadWorkRequest.setInputData(data.build())
        SyncWorkPolicy.tagsFor(taskID).forEach(uploadWorkRequest::addTag)
        if (network != null) {
            uploadWorkRequest.setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        }
        // Every request gets its own WorkManager ID so overlapping manual, scheduled and
        // followup runs are not dropped and a failed run cannot poison later runs.
        // Same-task runs are serialized inside SyncWorker while they execute.
        WorkManager.getInstance(mContext).enqueue(uploadWorkRequest.build())
    }

    fun queueEphemeral(task: Task) {
        task.id = Random().nextLong()
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putString(SyncWorker.TASK_EPHEMERAL, task.asJSON().toString())
        data.putLong(SyncWorker.CONFIG_GENERATION, ConfigurationGeneration.current(mContext))

        uploadWorkRequest.setInputData(data.build())
        SyncWorkPolicy.tagsFor(task.id).forEach(uploadWorkRequest::addTag)
        work(uploadWorkRequest.build())
    }

    private fun work(request: WorkRequest) {
        WorkManager
            .getInstance(mContext)
            .enqueue(request)
    }

    fun cancel() {
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(SyncWorkPolicy.workerTag())
    }

    fun cancel(tag: String) {
        if (tag.isBlank()) return
        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(tag)
    }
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
