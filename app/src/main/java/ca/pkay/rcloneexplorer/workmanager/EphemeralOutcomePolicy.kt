package ca.pkay.rcloneexplorer.workmanager

import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.R

/**
 * Pure outcome and staging-cleanup settlement for [EphemeralWorker].
 *
 * Terminal outcomes observed in the finally block have a fixed precedence:
 * a surviving child process wins, stopped/stale transfers are cancelled, and
 * a connectivity change observed during execution is only reported when no
 * stronger terminal outcome was recorded.
 */
internal object EphemeralOutcomePolicy {
    enum class UploadStagingCleanup {
        NONE,
        NOW,
        WHEN_LEASE_RESOLVED,
    }

    fun settleOutcome(
        initial: TransferOutcome,
        connectivityChanged: Boolean,
        stopped: Boolean,
        staleConfiguration: Boolean,
        processUnresolved: Boolean,
    ): TransferOutcome =
        when {
            processUnresolved -> TransferOutcome.PROCESS_STILL_RUNNING
            stopped || staleConfiguration -> TransferOutcome.CANCELLED
            connectivityChanged -> TransferOutcome.CONNECTIVITY_CHANGED
            else -> initial
        }

    fun uploadStagingCleanup(
        isUpload: Boolean,
        hasLease: Boolean,
        staleConfiguration: Boolean,
        processUnresolved: Boolean,
    ): UploadStagingCleanup =
        when {
            !isUpload -> {
                UploadStagingCleanup.NONE
            }

            hasLease -> {
                if (processUnresolved) {
                    UploadStagingCleanup.WHEN_LEASE_RESOLVED
                } else {
                    UploadStagingCleanup.NOW
                }
            }

            staleConfiguration && !processUnresolved -> {
                UploadStagingCleanup.NOW
            }

            else -> {
                UploadStagingCleanup.NONE
            }
        }

    @StringRes
    fun failureMessageRes(outcome: TransferOutcome): Int? =
        when (outcome) {
            TransferOutcome.SUCCESS,
            TransferOutcome.CANCELLED,
            -> {
                null
            }

            TransferOutcome.CONNECTIVITY_CHANGED -> {
                R.string.operation_failed_data_change
            }

            TransferOutcome.NO_UNMETERED -> {
                R.string.operation_failed_no_unmetered
            }

            TransferOutcome.NO_CONNECTION -> {
                R.string.operation_failed_no_connection
            }

            TransferOutcome.FAILED -> {
                R.string.operation_failed_unknown_rclone_error
            }

            TransferOutcome.PROCESS_STILL_RUNNING -> {
                R.string.operation_failed_process_still_running
            }
        }
}
