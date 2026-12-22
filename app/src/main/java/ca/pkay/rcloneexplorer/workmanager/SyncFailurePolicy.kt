package ca.pkay.rcloneexplorer.workmanager

import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.R

/**
 * Pure settlement policy for [SyncWorker] outcomes.
 *
 * Keeping these decisions independent from Android notifications and process
 * ownership lets the worker stay focused on orchestration while preserving the
 * ordering rules between terminal reasons, cleanup results and late flags.
 */
internal object SyncFailurePolicy {
    data class FailureMessage(
        @StringRes val resId: Int,
        val formatTitle: Boolean,
    )

    fun isTerminal(reason: SyncWorker.FailureReason): Boolean =
        when (reason) {
            SyncWorker.FailureReason.FOLLOWUP_CYCLE,
            SyncWorker.FailureReason.FILTER_MISSING,
            SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE,
            SyncWorker.FailureReason.PROCESS_STILL_RUNNING,
            SyncWorker.FailureReason.INVALID_SYNC_TARGET,
            SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
            SyncWorker.FailureReason.STALE_CONFIGURATION,
            SyncWorker.FailureReason.STALE_MANUAL_APPROVAL,
            -> {
                true
            }

            else -> {
                false
            }
        }

    /**
     * Settles the final failure reason after bounded cleanup has completed.
     * A surviving child must stay visible as PROCESS_STILL_RUNNING and terminal
     * pre-execution/follow-up/conflict reasons must not be overwritten by
     * cancellation or connectivity flags observed later.
     */
    fun reconcile(
        current: SyncWorker.FailureReason,
        residualProcess: Boolean,
        processExitedSuccessfully: Boolean,
        stopped: Boolean,
        connectivityChanged: Boolean,
    ): SyncWorker.FailureReason =
        when {
            residualProcess -> {
                SyncWorker.FailureReason.PROCESS_STILL_RUNNING
            }

            isTerminal(current) -> {
                current
            }

            processExitedSuccessfully -> {
                SyncWorker.FailureReason.NO_FAILURE
            }

            stopped -> {
                SyncWorker.FailureReason.CANCELLED
            }

            connectivityChanged -> {
                SyncWorker.FailureReason.CONNECTIVITY_CHANGED
            }

            else -> {
                current
            }
        }

    fun isPostSyncSuccess(
        reason: SyncWorker.FailureReason,
        processExitedSuccessfully: Boolean,
    ): Boolean =
        reason == SyncWorker.FailureReason.NO_FAILURE ||
            (processExitedSuccessfully && reason == SyncWorker.FailureReason.CANCELLED)

    fun isStaleConfiguration(reason: SyncWorker.FailureReason): Boolean =
        reason == SyncWorker.FailureReason.STALE_CONFIGURATION

    fun shouldFollowUpFailure(reason: SyncWorker.FailureReason): Boolean =
        reason != SyncWorker.FailureReason.FOLLOWUP_CYCLE &&
            reason != SyncWorker.FailureReason.PROCESS_STILL_RUNNING &&
            reason != SyncWorker.FailureReason.STALE_CONFIGURATION &&
            reason != SyncWorker.FailureReason.STALE_MANUAL_APPROVAL

    fun failureMessage(reason: SyncWorker.FailureReason): FailureMessage? =
        when (reason) {
            SyncWorker.FailureReason.NO_FAILURE,
            SyncWorker.FailureReason.CANCELLED,
            SyncWorker.FailureReason.STALE_CONFIGURATION,
            -> {
                null
            }

            SyncWorker.FailureReason.CONNECTIVITY_CHANGED -> {
                FailureMessage(R.string.operation_failed_data_change, formatTitle = true)
            }

            SyncWorker.FailureReason.NO_UNMETERED -> {
                FailureMessage(R.string.operation_failed_no_unmetered, formatTitle = true)
            }

            SyncWorker.FailureReason.NO_CONNECTION -> {
                FailureMessage(R.string.operation_failed_no_connection, formatTitle = true)
            }

            SyncWorker.FailureReason.RCLONE_ERROR -> {
                FailureMessage(R.string.operation_failed_rclone_error, formatTitle = true)
            }

            SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED,
            SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED,
            SyncWorker.FailureReason.INVALID_SYNC_TARGET,
            -> {
                FailureMessage(R.string.operation_failed, formatTitle = false)
            }

            SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE -> {
                FailureMessage(R.string.operation_failed_local_storage_unavailable, formatTitle = true)
            }

            SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED -> {
                FailureMessage(R.string.operation_failed_reselect_remote_folder, formatTitle = false)
            }

            SyncWorker.FailureReason.STALE_MANUAL_APPROVAL -> {
                FailureMessage(R.string.operation_failed_manual_approval_stale, formatTitle = false)
            }

            SyncWorker.FailureReason.TASK_DELETED -> {
                FailureMessage(R.string.operation_failed_notask, formatTitle = false)
            }

            SyncWorker.FailureReason.FOLLOWUP_CYCLE -> {
                FailureMessage(R.string.operation_failed_followup_cycle, formatTitle = true)
            }

            SyncWorker.FailureReason.FILTER_MISSING -> {
                FailureMessage(R.string.operation_failed_filter_missing, formatTitle = true)
            }

            SyncWorker.FailureReason.PROCESS_STILL_RUNNING -> {
                FailureMessage(R.string.operation_failed_process_still_running, formatTitle = true)
            }
        }
}
