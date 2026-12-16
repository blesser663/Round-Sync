package ca.pkay.rcloneexplorer.config

import android.content.Context
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.SyncManager

/**
 * Cancels work that belongs to the replaced configuration and rebuilds trigger
 * schedules from the imported database. Generation checks remain a second
 * safety boundary if WorkManager is temporarily unavailable.
 *
 * Callers must already hold `ConfigurationGenerationGate` so work cannot race
 * between the configuration commit and this reconciliation.
 */
internal class ConfigurationImportWorkCoordinator(
    private val cancelSyncWork: (Context) -> Unit = { context ->
        SyncManager(context).cancel()
    },
    private val reconcileTriggers: suspend (Context, Collection<Long>) -> Unit = { context, previousTriggerIds ->
        TriggerService(
            c = context,
            repository = LocalDataRepository(context),
        ).reconcileAfterImportLocked(previousTriggerIds)
    },
) {
    @Suppress("TooGenericExceptionCaught")
    suspend fun afterSuccessfulImport(
        context: Context,
        previousTriggerIds: Collection<Long>,
    ) {
        try {
            cancelSyncWork(context)
        } catch (e: RuntimeException) {
            FLog.e(TAG, "Unable to cancel queued sync work after import", e)
        }
        try {
            reconcileTriggers(context, previousTriggerIds)
        } catch (e: RuntimeException) {
            FLog.e(TAG, "Unable to reconcile trigger work after import", e)
        }
    }

    private companion object {
        const val TAG = "ConfigImportWork"
    }
}
