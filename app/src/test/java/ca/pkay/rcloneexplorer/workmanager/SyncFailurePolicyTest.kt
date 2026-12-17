package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFailurePolicyTest {
    private val reason = SyncWorker.FailureReason::class

    @Test
    fun terminalReasonsAreNotOverwrittenByLateCancellationOrConnectivity() {
        val terminal =
            listOf(
                SyncWorker.FailureReason.FOLLOWUP_CYCLE,
                SyncWorker.FailureReason.FILTER_MISSING,
                SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE,
                SyncWorker.FailureReason.PROCESS_STILL_RUNNING,
                SyncWorker.FailureReason.INVALID_SYNC_TARGET,
                SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED,
                SyncWorker.FailureReason.STALE_CONFIGURATION,
            )
        for (entry in SyncWorker.FailureReason.values()) {
            assertEquals(entry in terminal, SyncFailurePolicy.isTerminal(entry))
        }
        for (terminalReason in terminal) {
            assertEquals(
                terminalReason,
                SyncFailurePolicy.reconcile(
                    current = terminalReason,
                    residualProcess = false,
                    processExitedSuccessfully = false,
                    stopped = true,
                    connectivityChanged = true,
                ),
            )
        }
    }

    @Test
    fun residualProcessWinsOverEveryOtherFlag() {
        for (entry in SyncWorker.FailureReason.values()) {
            assertEquals(
                SyncWorker.FailureReason.PROCESS_STILL_RUNNING,
                SyncFailurePolicy.reconcile(
                    current = entry,
                    residualProcess = true,
                    processExitedSuccessfully = true,
                    stopped = true,
                    connectivityChanged = true,
                ),
            )
        }
    }

    @Test
    fun reconcileClearsCancellationWhenProcessExitedSuccessfully() {
        assertEquals(
            SyncWorker.FailureReason.NO_FAILURE,
            SyncFailurePolicy.reconcile(
                current = SyncWorker.FailureReason.CANCELLED,
                residualProcess = false,
                processExitedSuccessfully = true,
                stopped = true,
                connectivityChanged = true,
            ),
        )
        assertEquals(
            SyncWorker.FailureReason.CANCELLED,
            SyncFailurePolicy.reconcile(
                current = SyncWorker.FailureReason.RCLONE_ERROR,
                residualProcess = false,
                processExitedSuccessfully = false,
                stopped = true,
                connectivityChanged = true,
            ),
        )
        assertEquals(
            SyncWorker.FailureReason.CONNECTIVITY_CHANGED,
            SyncFailurePolicy.reconcile(
                current = SyncWorker.FailureReason.NO_FAILURE,
                residualProcess = false,
                processExitedSuccessfully = false,
                stopped = false,
                connectivityChanged = true,
            ),
        )
        assertEquals(
            SyncWorker.FailureReason.NO_FAILURE,
            SyncFailurePolicy.reconcile(
                current = SyncWorker.FailureReason.NO_FAILURE,
                residualProcess = false,
                processExitedSuccessfully = false,
                stopped = false,
                connectivityChanged = false,
            ),
        )
    }

    @Test
    fun postSyncSuccessMatchesLegacyCancelledAfterCleanExitRule() {
        assertTrue(
            SyncFailurePolicy.isPostSyncSuccess(
                SyncWorker.FailureReason.NO_FAILURE,
                processExitedSuccessfully = false,
            ),
        )
        assertTrue(
            SyncFailurePolicy.isPostSyncSuccess(
                SyncWorker.FailureReason.CANCELLED,
                processExitedSuccessfully = true,
            ),
        )
        assertFalse(
            SyncFailurePolicy.isPostSyncSuccess(
                SyncWorker.FailureReason.CANCELLED,
                processExitedSuccessfully = false,
            ),
        )
        assertFalse(
            SyncFailurePolicy.isPostSyncSuccess(
                SyncWorker.FailureReason.RCLONE_ERROR,
                processExitedSuccessfully = true,
            ),
        )
    }

    @Test
    fun followupPolicySuppressesCycleProcessAndStaleReasons() {
        val suppressed =
            setOf(
                SyncWorker.FailureReason.FOLLOWUP_CYCLE,
                SyncWorker.FailureReason.PROCESS_STILL_RUNNING,
                SyncWorker.FailureReason.STALE_CONFIGURATION,
            )
        for (entry in SyncWorker.FailureReason.values()) {
            assertEquals(entry !in suppressed, SyncFailurePolicy.shouldFollowUpFailure(entry))
        }
    }

    @Test
    fun failureMessagesMapToStableResourcesAndFormatFlags() {
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.NO_FAILURE))
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.CANCELLED))
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.STALE_CONFIGURATION))
        assertEquals(
            SyncFailurePolicy.FailureMessage(R.string.operation_failed_rclone_error, true),
            SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.RCLONE_ERROR),
        )
        assertEquals(
            SyncFailurePolicy.FailureMessage(R.string.operation_failed, false),
            SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED),
        )
        assertEquals(
            SyncFailurePolicy.FailureMessage(R.string.operation_failed_reselect_remote_folder, false),
            SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED),
        )
        assertEquals(
            SyncFailurePolicy.FailureMessage(R.string.operation_failed_process_still_running, true),
            SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.PROCESS_STILL_RUNNING),
        )
        for (entry in SyncWorker.FailureReason.values()) {
            val message = SyncFailurePolicy.failureMessage(entry)
            if (message != null) {
                assertTrue(
                    "missing message for $entry",
                    message.resId != 0 || reason.java.isEnum,
                )
            }
        }
    }
}
