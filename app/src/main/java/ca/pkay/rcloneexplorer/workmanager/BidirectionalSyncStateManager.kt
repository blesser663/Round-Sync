package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.data.DataRepository

/** Coordinates post-sync direction persistence with the pending-init marker. */
internal class BidirectionalSyncStateManager(
    private val task: Task,
    private val repository: DataRepository,
    private val store: InitialSyncCompletionStore,
    private val recoveryGuard: InitializationRecoveryGuard = InitializationRecoveryGuard(),
) {
    suspend fun persistCompletedTask(persistentTask: Boolean): SyncDirectionTransition.Outcome =
        when {
            !persistentTask -> {
                SyncDirectionTransition.Outcome.NotApplicable
            }

            task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                clearStaleMarker()
            }

            else -> {
                persistInitialCompletion()
            }
        }

    private suspend fun persistInitialCompletion(): SyncDirectionTransition.Outcome {
        val markerPersisted = store.markCompleted(task)
        // Record the last-resort guard before the database transition so a process
        // death during that write cannot erase the only completion evidence.
        val guardPersisted = if (markerPersisted) true else recoveryGuard.remember(task)
        // The database transition is still authoritative for preventing a repeat
        // --resync, so attempt it even when the fallback marker write fails.
        val transitionOutcome =
            SyncDirectionTransition.transitionAfterSync(
                task = task,
                repository = repository,
                persistentTask = true,
                successful = true,
            )
        return when {
            !markerPersisted -> {
                if (transitionOutcome is SyncDirectionTransition.Outcome.PersistenceFailed) {
                    if (!guardPersisted) {
                        transitionOutcome.cause.addSuppressed(
                            IllegalStateException("Initialization recovery guard persistence failed"),
                        )
                    }
                } else {
                    recoveryGuard.forget(task.id)
                    store.clear(task.id)
                }
                persistenceFailure(
                    "Could not persist bidirectional initialization completion marker",
                    transitionOutcome,
                )
            }

            transitionOutcome is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                transitionOutcome
            }

            store.clear(task.id) -> {
                recoveryGuard.forget(task.id)
                transitionOutcome
            }

            else -> {
                recoveryGuard.forget(task.id)
                persistenceFailure(
                    "Could not clear completed bidirectional initialization marker",
                    transitionOutcome,
                )
            }
        }
    }

    suspend fun recoverPendingInitialization(): SyncDirectionTransition.Outcome? {
        val outcome: SyncDirectionTransition.Outcome? =
            when {
                task.direction != SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL -> {
                    recoveryGuard.forget(task.id)
                    if (store.clear(task.id)) {
                        null
                    } else {
                        persistenceFailure("Could not clear stale bidirectional initialization marker")
                    }
                }

                store.isCompleted(task) -> {
                    recoverCompletedInitialization()
                }

                else -> {
                    when (recoveryGuard.matches(task)) {
                        InitializationRecoveryGuard.Match.MATCH -> {
                            recoverCompletedInitialization()
                        }

                        InitializationRecoveryGuard.Match.READ_ERROR -> {
                            persistenceFailure(
                                "Could not read pending bidirectional initialization marker",
                            )
                        }

                        InitializationRecoveryGuard.Match.NO_MATCH -> {
                            null
                        }
                    }
                }
            }
        return outcome
    }

    private suspend fun recoverCompletedInitialization(): SyncDirectionTransition.Outcome {
        val outcome =
            SyncDirectionTransition.transitionAfterSync(
                task = task,
                repository = repository,
                persistentTask = true,
                successful = true,
            )
        return when {
            outcome is SyncDirectionTransition.Outcome.PersistenceFailed -> {
                if (!recoveryGuard.remember(task)) {
                    persistenceFailure(
                        "Could not record pending bidirectional initialization marker",
                        outcome,
                    )
                } else {
                    outcome
                }
            }

            store.clear(task.id) -> {
                recoveryGuard.forget(task.id)
                outcome
            }

            else -> {
                recoveryGuard.forget(task.id)
                persistenceFailure(
                    "Could not clear recovered bidirectional initialization marker",
                    outcome,
                )
            }
        }
    }

    private fun clearStaleMarker(): SyncDirectionTransition.Outcome {
        recoveryGuard.forget(task.id)
        return if (store.clear(task.id)) {
            SyncDirectionTransition.Outcome.NotApplicable
        } else {
            persistenceFailure("Could not clear stale bidirectional initialization marker")
        }
    }

    private fun persistenceFailure(
        message: String,
        causeOutcome: SyncDirectionTransition.Outcome? = null,
    ): SyncDirectionTransition.Outcome.PersistenceFailed {
        val cause = IllegalStateException(message)
        if (causeOutcome is SyncDirectionTransition.Outcome.PersistenceFailed) {
            cause.addSuppressed(causeOutcome.cause)
        }
        return SyncDirectionTransition.Outcome.PersistenceFailed(cause)
    }
}
