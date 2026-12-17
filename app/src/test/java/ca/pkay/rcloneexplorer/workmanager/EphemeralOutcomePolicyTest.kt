package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.workmanager.EphemeralOutcomePolicy.UploadStagingCleanup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EphemeralOutcomePolicyTest {
    @Test
    fun settlementPrecedenceMatchesWorkerFinallyBlock() {
        assertEquals(
            TransferOutcome.PROCESS_STILL_RUNNING,
            EphemeralOutcomePolicy.settleOutcome(
                initial = TransferOutcome.FAILED,
                connectivityChanged = true,
                stopped = true,
                staleConfiguration = true,
                processUnresolved = true,
            ),
        )
        assertEquals(
            TransferOutcome.CANCELLED,
            EphemeralOutcomePolicy.settleOutcome(
                initial = TransferOutcome.SUCCESS,
                connectivityChanged = true,
                stopped = true,
                staleConfiguration = false,
                processUnresolved = false,
            ),
        )
        assertEquals(
            TransferOutcome.CANCELLED,
            EphemeralOutcomePolicy.settleOutcome(
                initial = TransferOutcome.SUCCESS,
                connectivityChanged = true,
                stopped = false,
                staleConfiguration = true,
                processUnresolved = false,
            ),
        )
        assertEquals(
            TransferOutcome.CONNECTIVITY_CHANGED,
            EphemeralOutcomePolicy.settleOutcome(
                initial = TransferOutcome.SUCCESS,
                connectivityChanged = true,
                stopped = false,
                staleConfiguration = false,
                processUnresolved = false,
            ),
        )
        assertEquals(
            TransferOutcome.SUCCESS,
            EphemeralOutcomePolicy.settleOutcome(
                initial = TransferOutcome.SUCCESS,
                connectivityChanged = false,
                stopped = false,
                staleConfiguration = false,
                processUnresolved = false,
            ),
        )
    }

    @Test
    fun uploadStagingCleanupWaitsForSurvivingLeaseAndHandlesStaleAdmission() {
        assertEquals(
            UploadStagingCleanup.NONE,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = false,
                hasLease = true,
                staleConfiguration = true,
                processUnresolved = true,
            ),
        )
        assertEquals(
            UploadStagingCleanup.WHEN_LEASE_RESOLVED,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = true,
                hasLease = true,
                staleConfiguration = false,
                processUnresolved = true,
            ),
        )
        assertEquals(
            UploadStagingCleanup.NOW,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = true,
                hasLease = true,
                staleConfiguration = false,
                processUnresolved = false,
            ),
        )
        assertEquals(
            UploadStagingCleanup.NOW,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = true,
                hasLease = false,
                staleConfiguration = true,
                processUnresolved = false,
            ),
        )
        assertEquals(
            UploadStagingCleanup.NONE,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = true,
                hasLease = false,
                staleConfiguration = false,
                processUnresolved = false,
            ),
        )
        assertEquals(
            UploadStagingCleanup.NONE,
            EphemeralOutcomePolicy.uploadStagingCleanup(
                isUpload = true,
                hasLease = false,
                staleConfiguration = true,
                processUnresolved = true,
            ),
        )
    }

    @Test
    fun outcomeMessagesKeepSuccessAndCancellationSeparate() {
        assertNull(EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.SUCCESS))
        assertNull(EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.CANCELLED))
        assertEquals(
            R.string.operation_failed_data_change,
            EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.CONNECTIVITY_CHANGED),
        )
        assertEquals(
            R.string.operation_failed_no_unmetered,
            EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.NO_UNMETERED),
        )
        assertEquals(
            R.string.operation_failed_no_connection,
            EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.NO_CONNECTION),
        )
        assertEquals(
            R.string.operation_failed_unknown_rclone_error,
            EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.FAILED),
        )
        assertEquals(
            R.string.operation_failed_process_still_running,
            EphemeralOutcomePolicy.failureMessageRes(TransferOutcome.PROCESS_STILL_RUNNING),
        )
    }
}
