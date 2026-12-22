package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFailurePolicyTest {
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
                SyncWorker.FailureReason.STALE_MANUAL_APPROVAL,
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
                SyncWorker.FailureReason.STALE_MANUAL_APPROVAL,
            )
        for (entry in SyncWorker.FailureReason.values()) {
            assertEquals(entry !in suppressed, SyncFailurePolicy.shouldFollowUpFailure(entry))
        }
    }

    @Test
    fun failureMessagesAreNullForNonFailureReasons() {
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.NO_FAILURE))
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.CANCELLED))
        assertNull(SyncFailurePolicy.failureMessage(SyncWorker.FailureReason.STALE_CONFIGURATION))
    }

    @Test
    fun failureMessagesMapToStableResourcesAndFormatFlags() {
        val expected =
            mapOf(
                SyncWorker.FailureReason.CONNECTIVITY_CHANGED to
                    failureMessage(R.string.operation_failed_data_change, true),
                SyncWorker.FailureReason.NO_UNMETERED to
                    failureMessage(R.string.operation_failed_no_unmetered, true),
                SyncWorker.FailureReason.NO_CONNECTION to
                    failureMessage(R.string.operation_failed_no_connection, true),
                SyncWorker.FailureReason.RCLONE_ERROR to
                    failureMessage(R.string.operation_failed_rclone_error, true),
                SyncWorker.FailureReason.INITIALIZATION_PERSISTENCE_FAILED to
                    failureMessage(R.string.operation_failed, false),
                SyncWorker.FailureReason.REMOTE_RESOLUTION_FAILED to
                    failureMessage(R.string.operation_failed, false),
                SyncWorker.FailureReason.INVALID_SYNC_TARGET to
                    failureMessage(R.string.operation_failed, false),
                SyncWorker.FailureReason.LOCAL_STORAGE_UNAVAILABLE to
                    failureMessage(R.string.operation_failed_local_storage_unavailable, true),
                SyncWorker.FailureReason.REMOTE_PATH_RESELECTION_REQUIRED to
                    failureMessage(R.string.operation_failed_reselect_remote_folder, false),
                SyncWorker.FailureReason.STALE_MANUAL_APPROVAL to
                    failureMessage(R.string.operation_failed_manual_approval_stale, false),
                SyncWorker.FailureReason.TASK_DELETED to
                    failureMessage(R.string.operation_failed_notask, false),
                SyncWorker.FailureReason.FOLLOWUP_CYCLE to
                    failureMessage(R.string.operation_failed_followup_cycle, true),
                SyncWorker.FailureReason.FILTER_MISSING to
                    failureMessage(R.string.operation_failed_filter_missing, true),
                SyncWorker.FailureReason.PROCESS_STILL_RUNNING to
                    failureMessage(R.string.operation_failed_process_still_running, true),
            )
        val nullReasons =
            setOf(
                SyncWorker.FailureReason.NO_FAILURE,
                SyncWorker.FailureReason.CANCELLED,
                SyncWorker.FailureReason.STALE_CONFIGURATION,
            )
        assertEquals(SyncWorker.FailureReason.values().toSet() - nullReasons, expected.keys)

        for (entry in SyncWorker.FailureReason.values()) {
            val message = SyncFailurePolicy.failureMessage(entry)
            assertEquals("message mapping for $entry", expected[entry], message)
            if (message != null) {
                assertTrue("missing resource for $entry", message.resId != 0)
            }
        }
    }

    private fun failureMessage(
        resId: Int,
        formatTitle: Boolean,
    ): SyncFailurePolicy.FailureMessage = SyncFailurePolicy.FailureMessage(resId, formatTitle)
}
