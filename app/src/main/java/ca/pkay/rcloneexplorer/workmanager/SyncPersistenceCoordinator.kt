package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository

internal interface SyncPersistenceEnvironment {
    fun task(): Task

    fun isPersistentTask(): Boolean

    fun repository(): DataRepository

    fun initialSyncStore(): InitialSyncCompletionStore
}

internal interface SyncPersistenceLogging {
    fun warning(message: String)

    fun error(
        message: String,
        cause: Throwable,
    )
}

/**
 * Owns bidirectional initialization marker recovery and completion
 * persistence for [SyncWorker]. Failure reasons are returned to the worker so
 * outcome settlement keeps its existing precedence.
 */
internal class SyncPersistenceCoordinator(
    private val environment: SyncPersistenceEnvironment,
    private val logging: SyncPersistenceLogging,
    private val recoveryGuard: InitializationRecoveryGuard = InitializationRecoveryGuard(),
) {
    fun clearPendingInitialization(
        taskId: Long,
        failureMessage: String,
    ) {
        recoveryGuard.forget(taskId)
        if (!environment.initialSyncStore().clear(taskId)) {
            logging.warning(failureMessage)
        }
    }

    /**
     * Recovers a completed initialization whose direction transition previously
     * failed to persist. Returns `null` when the task may proceed, otherwise the
     * failure reason that must stop the run.
     */
    suspend fun recoverPendingInitialization(): SyncWorker.FailureReason? {
        if (!environment.isPersistentTask()) return null
        val outcome =
            BidirectionalSyncStateManager(
                task = environment.task(),
                repository = environment.repository(),
                store = environment.initialSyncStore(),
                recoveryGuard = recoveryGuard,
            ).recoverPendingInitialization()
        return when (outcome) {
            null,
            SyncDirectionTransition.Outcome.NotApplicable,
            SyncDirectionTransition.Outcome.Transitioned,
            SyncDirectionTransition.Outcome.DirectionChanged,
            -> {
                null
            }

            SyncDirectionTransition.Outcome.SyncIdentityChanged -> {
                logging.warning("Task changed while resolving pending bidirectional initialization")
                SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED
            }

            SyncDirectionTransition.Outcome.TaskDeleted -> {
                SyncWorker.FailureReason.TASK_DELETED
            }

            is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                logging.error(
                    "Could not resolve completed bidirectional initialization",
                    outcome.cause,
                )
                SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED
            }
        }
    }

    suspend fun persistCompletedBidirectionalTask(): Boolean {
        if (!environment.isPersistentTask()) return true
        val outcome =
            BidirectionalSyncStateManager(
                task = environment.task(),
                repository = environment.repository(),
                store = environment.initialSyncStore(),
                recoveryGuard = recoveryGuard,
            ).persistCompletedTask(persistentTask = true)
        return when (outcome) {
            SyncDirectionTransition.Outcome.NotApplicable,
            SyncDirectionTransition.Outcome.Transitioned,
            SyncDirectionTransition.Outcome.DirectionChanged,
            SyncDirectionTransition.Outcome.SyncIdentityChanged,
            SyncDirectionTransition.Outcome.TaskDeleted,
            -> {
                true
            }

            is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                logging.error(
                    "Could not persist completed bidirectional sync direction",
                    outcome.cause,
                )
                false
            }
        }
    }
}
