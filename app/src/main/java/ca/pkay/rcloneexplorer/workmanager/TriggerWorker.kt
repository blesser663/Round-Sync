package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import ca.pkay.rcloneexplorer.appContainer

class TriggerWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    companion object {
        const val TRIGGER_ID = "TRIGGER_ID"

        internal suspend fun dispatch(
            inputData: Data,
            runTriggerWork: suspend (Long, TriggerWorkKind?) -> Unit,
        ): Result {
            val triggerId = inputData.getLong(TRIGGER_ID, -1L)
            if (triggerId == -1L) {
                return Result.failure()
            }
            val kind =
                inputData.getString(TriggerService.WORK_KIND)?.let { name ->
                    TriggerWorkKind.entries.firstOrNull { it.name == name }
                }
            runTriggerWork(triggerId, kind)
            return Result.success()
        }
    }

    override suspend fun doWork(): Result =
        dispatch(inputData) { triggerId, kind ->
            applicationContext.appContainer.triggerService.runTriggerWork(triggerId, kind)
        }
}
