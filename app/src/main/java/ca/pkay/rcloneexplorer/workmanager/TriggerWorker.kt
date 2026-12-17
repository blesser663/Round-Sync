package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.Services.TriggerWorkKind
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.util.FLog
import kotlinx.coroutines.CancellationException

class TriggerWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    companion object {
        const val TRIGGER_ID = "TRIGGER_ID"
        const val CONFIG_GENERATION = ConfigurationGeneration.REQUEST_KEY
        private const val TAG = "TriggerWorker"

        internal suspend fun dispatch(
            inputData: Data,
            currentGeneration: Long = 0L,
            runTriggerWork: suspend (Long, TriggerWorkKind?) -> Unit,
        ): Result {
            val triggerId = inputData.getLong(TRIGGER_ID, -1L)
            val requestedGeneration = inputData.getLong(CONFIG_GENERATION, 0L)
            if (triggerId == -1L || requestedGeneration != currentGeneration) {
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

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result =
        ConfigurationGenerationGate.withLock {
            // Recover a crash-interrupted import and complete any reconciliation
            // left pending by an earlier failure before observing the generation.
            try {
                reconcilePendingConfigurationIfNeededLocked(applicationContext) {
                    applicationContext.appContainer.triggerService.reconcileAfterImportLocked(emptyList())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FLog.e(TAG, "Unable to reconcile pending trigger work", e)
                return@withLock Result.failure()
            }
            dispatch(
                inputData = inputData,
                currentGeneration = ConfigurationGeneration.current(applicationContext),
            ) { triggerId, kind ->
                applicationContext.appContainer.triggerService.runTriggerWorkLocked(triggerId, kind)
            }
        }
}
