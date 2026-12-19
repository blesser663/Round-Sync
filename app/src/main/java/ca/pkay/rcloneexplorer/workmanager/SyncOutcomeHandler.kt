package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Database.ConfigurationGenerationGate

internal data class SyncOutcomeTask(
    val taskId: Long,
    val title: String,
    val followupChain: List<Long>,
    val successFollowup: Long?,
    val failureFollowup: Long?,
)

internal interface SyncOutcomeFormatter {
    fun failureContent(reason: SyncWorker.FailureReason): String?

    fun log(message: String)

    fun logWarning(message: String)
}

internal interface SyncPostSyncRuntime {
    fun nextNotificationId(): Int

    suspend fun isRequestGenerationCurrent(): Boolean

    suspend fun persistCompletedTask(): Boolean

    fun updateFailureReason(reason: SyncWorker.FailureReason)
}

/**
 * Delivers sync completion notifications, persistence outcomes and follow-up
 * scheduling. Ordering mirrors the worker contract: persistence runs under the
 * configuration gate, stale requests are reported as cancellations, and
 * follow-ups are bounded and revalidated before enqueueing.
 */
internal class SyncOutcomeHandler(
    private val task: SyncOutcomeTask,
    private val presenter: SyncResultPresenter,
    private val scheduleFollowup: (Long, List<Long>) -> Unit,
    private val formatter: SyncOutcomeFormatter,
) {
    private enum class PostSyncPersistence {
        STALE,
        PERSISTED,
        FAILED,
    }

    suspend fun postSync(
        initialReason: SyncWorker.FailureReason,
        processExitedSuccessfully: Boolean,
        runtime: SyncPostSyncRuntime,
    ): SyncWorker.FailureReason {
        var reason = initialReason
        val notificationId = runtime.nextNotificationId()
        val syncSucceeded =
            SyncFailurePolicy.isPostSyncSuccess(reason, processExitedSuccessfully)
        if (syncSucceeded) {
            var persistence = PostSyncPersistence.FAILED
            ConfigurationGenerationGate.withLock {
                persistence =
                    when {
                        !runtime.isRequestGenerationCurrent() -> {
                            reason = SyncWorker.FailureReason.STALE_CONFIGURATION
                            runtime.updateFailureReason(reason)
                            PostSyncPersistence.STALE
                        }

                        runtime.persistCompletedTask() -> {
                            PostSyncPersistence.PERSISTED
                        }

                        else -> {
                            reason = SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED
                            runtime.updateFailureReason(reason)
                            PostSyncPersistence.FAILED
                        }
                    }
            }
            when (persistence) {
                PostSyncPersistence.STALE -> {
                    presenter.showCancelled(task.title, notificationId, task.taskId)
                }

                PostSyncPersistence.PERSISTED -> {
                    presenter.showSuccess(task.title, notificationId, task.taskId)
                    followupTask(task.successFollowup, runtime)
                }

                PostSyncPersistence.FAILED -> {
                    showFailure(notificationId, reason, runtime)
                }
            }
            return reason
        }

        if (reason == SyncWorker.FailureReason.CANCELLED) {
            presenter.showCancelled(task.title, notificationId, task.taskId)
        } else {
            showFailure(notificationId, reason, runtime)
        }
        return reason
    }

    private suspend fun showFailure(
        notificationId: Int,
        reason: SyncWorker.FailureReason,
        runtime: SyncPostSyncRuntime,
    ) {
        if (SyncFailurePolicy.isStaleConfiguration(reason)) {
            presenter.showCancelled(task.title, notificationId, task.taskId)
            return
        }
        val content = formatter.failureContent(reason) ?: return
        presenter.showFail(task.title, notificationId, task.taskId, content)
        if (SyncFailurePolicy.shouldFollowUpFailure(reason)) {
            followupTask(task.failureFollowup, runtime)
        }
    }

    private suspend fun followupTask(
        followupId: Long?,
        runtime: SyncPostSyncRuntime,
    ) {
        if (followupId == null || followupId == -1L) {
            return
        }
        val nextChain = SyncFollowupChain.next(task.followupChain, task.taskId)
        if (nextChain == null) {
            formatter.log("Blocked follow-up chain exceeding ${SyncFollowupChain.MAX_DEPTH} tasks")
            return
        }
        ConfigurationGenerationGate.withLock {
            if (runtime.isRequestGenerationCurrent()) {
                scheduleFollowup(followupId, nextChain)
            } else {
                formatter.logWarning("Dropping stale follow-up request after configuration change")
            }
        }
    }
}
