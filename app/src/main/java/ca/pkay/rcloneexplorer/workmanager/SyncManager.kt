package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import java.util.Random

class SyncManager(private var mContext: Context) {


    fun queue(trigger: Trigger) {
        queue(trigger.triggerTarget)
    }

    fun queue(task: Task) {
        queue(task.id)
    }

    fun queueScheduled(task: Task) {
        enqueue(task.id, if (task.wifionly) NetworkType.UNMETERED else NetworkType.CONNECTED)
    }

    fun queue(taskID: Long) = enqueue(taskID, null)

    private fun enqueue(taskID: Long, network: NetworkType?) {
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putLong(SyncWorker.TASK_ID, taskID)

        uploadWorkRequest.setInputData(data.build())
        uploadWorkRequest.addTag(taskID.toString())
        if (network != null) {
            uploadWorkRequest.setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        }
        WorkManager.getInstance(mContext).enqueueUniqueWork(
            "sync-$taskID", ExistingWorkPolicy.KEEP, uploadWorkRequest.build()
        )
    }

    fun queueEphemeral(task: Task) {

        task.id = Random().nextLong()
        val uploadWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()

        val data = Data.Builder()
        data.putString(SyncWorker.TASK_EPHEMERAL, task.asJSON().toString())

        uploadWorkRequest.setInputData(data.build())
        uploadWorkRequest.addTag(task.id.toString())
        work(uploadWorkRequest.build())
    }

    private fun work(request: WorkRequest) {
        WorkManager.getInstance(mContext)
            .enqueue(request)
    }

    fun cancel() {
        WorkManager.getInstance(mContext)
            .cancelAllWorkByTag(SyncWorker::class.java.name)
    }
    fun cancel(tag: String) {

        WorkManager
            .getInstance(mContext)
            .cancelAllWorkByTag(tag)
    }
}