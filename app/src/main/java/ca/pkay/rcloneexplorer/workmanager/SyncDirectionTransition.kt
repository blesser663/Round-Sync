package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.sync.syncIdentity
import kotlinx.coroutines.CancellationException

/**
 * Persists the one-time transition from the initial bisync direction to the
 * incremental bidirectional direction only after a successful run.
 */
internal object SyncDirectionTransition {
    sealed interface Outcome {
        data object NotApplicable : Outcome

        data object Transitioned : Outcome

        data object TaskDeleted : Outcome

        data object DirectionChanged : Outcome

        data object SyncIdentityChanged : Outcome

        data class PersistenceFailed(
            val cause: Exception,
        ) : Outcome
    }

    /**
     * Atomically transitions only `task_direction` from initial to incremental
     * when the stored row still matches the task's synchronization identity.
     * Concurrent edits to unrelated columns are preserved, and a deleted,
     * re-directed or re-configured row is reported without recreating or
     * overwriting it. Repository failures become a PersistenceFailed outcome;
     * cancellation propagates.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun transitionAfterSync(
        task: Task,
        repository: DataRepository,
        persistentTask: Boolean,
        successful: Boolean,
    ): Outcome {
        if (!successful || !persistentTask || task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL) {
            return Outcome.NotApplicable
        }
        return try {
            val updatedRows =
                repository.updateTaskDirectionIfCurrent(
                    expectedTask = task,
                    newDirection = SyncDirectionObject.SYNC_BIDIRECTIONAL,
                )
            if (updatedRows > 0) {
                task.direction = SyncDirectionObject.SYNC_BIDIRECTIONAL
                Outcome.Transitioned
            } else {
                val current = repository.getTask(task.id)
                when {
                    current == null -> {
                        Outcome.TaskDeleted
                    }

                    current.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                        task.direction = current.direction
                        Outcome.DirectionChanged
                    }

                    current.syncIdentity() != task.syncIdentity() -> {
                        Outcome.SyncIdentityChanged
                    }

                    else -> {
                        Outcome.PersistenceFailed(
                            IllegalStateException("Direction transition affected no rows"),
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.PersistenceFailed(e)
        }
    }

    suspend fun onSyncFinished(
        task: Task,
        repository: DataRepository,
        persistentTask: Boolean,
        successful: Boolean,
    ): Boolean =
        when (val outcome = transitionAfterSync(task, repository, persistentTask, successful)) {
            Outcome.Transitioned -> true
            is Outcome.PersistenceFailed -> throw outcome.cause
            else -> false
        }
}
