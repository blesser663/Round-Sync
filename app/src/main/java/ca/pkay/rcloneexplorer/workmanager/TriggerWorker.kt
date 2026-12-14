package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Services.TriggerService

class TriggerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val TRIGGER_ID = "TRIGGER_ID"
    }

    override suspend fun doWork(): Result {
        val triggerId = inputData.getLong(TRIGGER_ID, -1L)
        if (triggerId == -1L) {
            return Result.failure()
        }
        TriggerService(applicationContext).runTriggerWork(triggerId)
        return Result.success()
    }
}
