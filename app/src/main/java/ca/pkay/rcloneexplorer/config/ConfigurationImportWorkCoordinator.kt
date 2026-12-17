package ca.pkay.rcloneexplorer.config

import android.content.Context
import ca.pkay.rcloneexplorer.Database.ConfigurationGeneration
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorkEnqueueGate
import kotlinx.coroutines.CancellationException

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
        EphemeralTaskManager(context).cancel()
    },
    private val reconcileTriggers: suspend (Context, Collection<Long>) -> Unit = { context, previousTriggerIds ->
        TriggerService(
            c = context,
            repository = LocalDataRepository(context),
        ).reconcileAfterImportLocked(previousTriggerIds)
    },
) {
    suspend fun afterSuccessfulImport(
        context: Context,
        previousTriggerIds: Collection<Long>,
    ) {
        cancelSyncWorkSafely(context)
        reconcileAfterSuccessfulImport(context, previousTriggerIds)
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun reconcileAfterSuccessfulImport(
        context: Context,
        previousTriggerIds: Collection<Long>,
    ) {
        try {
            reconcileTriggers(context, previousTriggerIds)
            // Clear only after reconciliation succeeded; failures keep the
            // durable marker so startup or a later worker retries.
            ConfigurationGeneration.clearReconciliationPending(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FLog.e(TAG, "Unable to reconcile trigger work after import", e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun cancelSyncWorkSafely(context: Context) {
        SyncWorkEnqueueGate.withLock {
            try {
                cancelSyncWork(context)
            } catch (e: RuntimeException) {
                FLog.e(TAG, "Unable to cancel queued sync work after import", e)
            }
        }
    }

    companion object {
        private const val TAG = "ConfigImportWork"

        /**
         * Commits the pending generation and cancels old-generation sync work
         * inside the same leaf gate used by [SyncManager]. A fresh request
         * enqueued after the import therefore either serializes before the
         * cancel (as an old-generation request that is removed) or waits for
         * the new generation and enqueues after the cancel without being lost.
         */
        @Suppress("TooGenericExceptionCaught")
        fun completeImportAndCancelSyncWork(
            context: Context,
            completeGeneration: () -> Long,
            cancelSyncWork: (Context) -> Unit,
            beforeLock: () -> Unit = {},
        ) {
            beforeLock()
            SyncWorkEnqueueGate.withLock {
                completeGeneration()
                try {
                    cancelSyncWork(context)
                } catch (e: RuntimeException) {
                    FLog.e(TAG, "Unable to cancel queued sync work after import", e)
                }
            }
        }
    }
}
