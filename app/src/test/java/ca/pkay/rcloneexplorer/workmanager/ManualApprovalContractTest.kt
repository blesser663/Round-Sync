package ca.pkay.rcloneexplorer.workmanager

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.impl.utils.futures.SettableFuture
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ManualApprovalContractTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ManualRunStatusStore.resetForTest(context)
    }

    private fun task() =
        Task(42L).apply {
            title = "Photos"
            remoteId = "files"
            remoteType = RemoteItem.GOOGLE_DRIVE
            remotePath = "photos"
            localPath = "/sdcard/photos"
            direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            filterId = 7L
            deleteExcluded = true
            md5sum = true
            wifionly = true
        }

    private fun filter() =
        Filter(7L).apply {
            title = "Rules"
            setFiltersRaw("+ *.jpg\n- *.tmp")
        }

    @Test
    fun approvalRoundTripsThroughJsonAndMatchesUnchangedConfiguration() {
        val captured = ManualTransferApproval.capture(task(), filter())
        assertTrue(captured is ManualApprovalCapture.Valid)
        val approval = (captured as ManualApprovalCapture.Valid).approval
        val decoded = ManualTransferApproval.decode(approval.encode())
        assertEquals(approval, decoded)
        assertTrue(decoded!!.compare(task(), filter()).matches)
    }

    @Test
    fun copyApprovalRejectsDirectionEditUnderSameTaskId() {
        val approval = (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid).approval
        val edited =
            task().apply {
                direction = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                remotePath = "changed"
            }
        val comparison = approval.compare(edited, filter())
        assertFalse(comparison.matches)
        assertTrue(ApprovalChange.DIRECTION in comparison.changes)
        assertTrue(ApprovalChange.REMOTE_PATH in comparison.changes)
    }

    @Test
    fun approvalRejectsTaskReplacementUnderAnotherId() {
        val approval =
            (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid)
                .approval
        val replaced = task().duplicate(newId = 43L)
        val comparison = approval.compare(replaced, filter())
        assertFalse(comparison.matches)
        assertTrue(comparison.taskDeleted)
        assertTrue(ApprovalChange.TASK_DELETED in comparison.changes)
    }

    @Test
    fun approvalRejectsFilterContentDeletionOptionsAndTaskDeletionChanges() {
        val approval = (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid).approval
        val changedFilter = filter().apply { setFiltersRaw("- *.jpg") }
        assertTrue(ApprovalChange.FILTER in approval.compare(task(), changedFilter).changes)
        assertTrue(ApprovalChange.FILTER in approval.compare(task(), null).changes)
        assertNull(ManualTransferApproval.decode("{not-json"))
        val edited =
            task().apply {
                deleteExcluded = false
                md5sum = false
                wifionly = false
            }
        val changes = approval.compare(edited, filter()).changes
        assertTrue(ApprovalChange.DELETE_EXCLUDED in changes)
        assertTrue(ApprovalChange.MD5SUM in changes)
        assertTrue(ApprovalChange.WIFI_ONLY in changes)
        val deleted = approval.compare(null, null)
        assertTrue(deleted.taskDeleted)
        assertTrue(ApprovalChange.TASK_DELETED in deleted.changes)
    }

    @Test
    fun sftpApprovalCapturesExactOperandAndRootModeAndRejectsReselection() {
        val home =
            Task(1).apply {
                remoteId = "files"
                remoteType = RemoteItem.SFTP
                remotePath = "/photos"
                remoteRootMode = false
                localPath = "/local"
                direction = SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
            }
        val root = home.duplicate(newId = 2).apply { remoteRootMode = true }
        val homeApproval =
            (ManualTransferApproval.capture(home, null) as ManualApprovalCapture.Valid).approval
        val rootApproval =
            (ManualTransferApproval.capture(root, null) as ManualApprovalCapture.Valid).approval
        assertEquals("files:photos", homeApproval.sftpOperand)
        assertEquals("HOME", homeApproval.sftpRootLabel)
        assertEquals("files:/photos", rootApproval.sftpOperand)
        assertEquals("FILESYSTEM_ROOT", rootApproval.sftpRootLabel)
        val rootSameTask = root.duplicate(newId = home.id)
        assertTrue(ApprovalChange.SFTP_ROOT_MODE in homeApproval.compare(rootSameTask, null).changes)
        assertTrue(ApprovalChange.EFFECTIVE_OPERAND in homeApproval.compare(rootSameTask, null).changes)

        val ambiguous = home.duplicate(newId = 3).apply { remoteRootMode = null }
        assertEquals(
            ManualApprovalCapture.Invalid(ApprovalValidationError.REMOTE_PATH_RESELECTION_REQUIRED),
            ManualTransferApproval.capture(ambiguous, null),
        )
        val missingFilter = task().apply { filterId = 9L }
        assertEquals(
            ManualApprovalCapture.Invalid(ApprovalValidationError.MISSING_FILTER),
            ManualTransferApproval.capture(missingFilter, null),
        )
    }

    @Test
    fun statusStoreKeepsLatestRequestAndPersistsThroughRecreation() {
        val store = ManualRunStatusStore.get(context)
        val first =
            ManualRunStatus(
                requestId = "run-1",
                taskId = 42L,
                phase = ManualRunPhase.QUEUED,
            )
        store.put(first)
        assertNotNull(store.get(42L))
        val finished =
            first.copy(
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.STALE_APPROVAL,
                changedFields = listOf(ApprovalChange.DIRECTION.name),
            )
        store.updateIfCurrent(finished)
        val latest =
            ManualRunStatus(
                requestId = "run-2",
                taskId = 42L,
                phase = ManualRunPhase.QUEUED,
            )
        store.put(latest)
        // An older worker finishing must not overwrite the newer run.
        store.updateIfCurrent(finished.copy(outcome = ManualRunOutcome.FAILED))
        assertEquals(latest.requestId, store.get(42L)?.requestId)
        assertEquals(ManualRunPhase.QUEUED, store.get(42L)?.phase)
        ManualRunStatusStore.discardInstanceForTest()
        val recreated = ManualRunStatusStore.get(context)
        assertEquals("run-2", recreated.get(42L)?.requestId)
        assertEquals(ManualRunPhase.QUEUED, recreated.get(42L)?.phase)
    }

    @Test
    fun unchangedTaskCannotBeQueuedAcrossAnImport() {
        val approval = (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid).approval
        val manager =
            SyncManager(context).apply {
                generationProvider = { 6L }
                workEnqueuer = { error("A different configuration must never be enqueued") }
            }
        assertFalse(manager.queueReviewed(task(), approval, 5L))
        assertNull(ManualRunStatusStore.get(context).get(42L))
    }

    @Test
    fun delayedEnqueueFailuresOnlyAffectTheCurrentRequest() {
        val approval = (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid).approval
        val store = ManualRunStatusStore.get(context)
        val manager = SyncManager(context).apply { generationProvider = { 1L } }
        val first = SettableFuture.create<Void>()
        val second = SettableFuture.create<Void>()
        manager.workEnqueuer = { first }
        assertTrue(manager.queueReviewed(task(), approval, 1L))
        manager.workEnqueuer = { second }
        assertTrue(manager.queueReviewed(task(), approval, 1L))
        val queued = store.get(42L)!!
        first.setException(IllegalStateException("old request"))
        assertEquals(queued, store.get(42L))
        second.setException(IllegalStateException("private error"))
        val failed = store.get(42L)!!
        assertEquals(ManualRunOutcome.ENQUEUE_FAILED, failed.outcome)
        assertTrue(failed.needsReview)
        assertFalse(failed.encode().contains("private error"))
        store.updateIfCurrent(queued.copy(phase = ManualRunPhase.RUNNING))
        assertEquals(failed, store.get(42L))
    }

    @Test
    fun queueReviewedCarriesCredentialFreeRequestDataAndRecordsEnqueueFailure() {
        val store = ManualRunStatusStore.get(context)
        val approval =
            (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid)
                .approval
        val manager =
            SyncManager(context).apply {
                generationProvider = { 5L }
            }
        var enqueuedData: Map<String, Any?>? = null
        manager.workEnqueuer = { request ->
            enqueuedData = request.workSpec.input.keyValueMap
            null
        }
        manager.queueReviewed(task(), approval, 5L)

        val data = enqueuedData!!
        assertEquals(setOf("TASK_ID", "CONFIG_GENERATION", "MANUAL_APPROVAL", "MANUAL_REQUEST_ID"), data.keys)
        assertEquals(42L, data["TASK_ID"])
        assertEquals(5L, data["CONFIG_GENERATION"])
        assertEquals(approval.encode(), data["MANUAL_APPROVAL"])
        val requestId = data["MANUAL_REQUEST_ID"] as String
        assertEquals(ManualRunPhase.QUEUED, store.get(42L)?.phase)
        assertEquals(requestId, store.get(42L)?.requestId)
        val encoded = approval.encode()
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("key_file"))
        assertFalse(data.keys.any { it.contains("credential", ignoreCase = true) })

        manager.workEnqueuer = { throw IllegalArgumentException("queue failed") }
        var failed = false
        try {
            manager.queueReviewed(task(), approval, 5L)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue("queueReviewed must propagate enqueue failure", failed)
        val status = store.get(42L)!!
        assertEquals(ManualRunPhase.TERMINAL, status.phase)
        assertEquals(ManualRunOutcome.ENQUEUE_FAILED, status.outcome)
        assertFalse(status.needsReview)
    }

    @Test
    fun queueReviewedRecordsOversizedInputEnqueueFailureWithoutEnqueuing() {
        val store = ManualRunStatusStore.get(context)
        val hugeTask =
            task().apply {
                title = "x".repeat(12_000)
            }
        val approval =
            (ManualTransferApproval.capture(hugeTask, filter()) as ManualApprovalCapture.Valid)
                .approval
        var enqueued = false
        val manager =
            SyncManager(context).apply {
                generationProvider = { 3L }
                workEnqueuer = {
                    enqueued = true
                    null
                }
            }
        var failed = false
        try {
            manager.queueReviewed(hugeTask, approval, 3L)
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue("Oversized WorkManager input must fail the enqueue", failed)
        assertFalse(enqueued)
        val status = store.get(hugeTask.id)!!
        assertEquals(ManualRunPhase.TERMINAL, status.phase)
        assertEquals(ManualRunOutcome.ENQUEUE_FAILED, status.outcome)
    }

    @Test
    fun statusUpdatesIgnoreClearedOrReplacedRequests() {
        val store = ManualRunStatusStore.get(context)
        store.put(
            ManualRunStatus(
                requestId = "old",
                taskId = 42L,
                phase = ManualRunPhase.QUEUED,
            ),
        )
        store.put(
            ManualRunStatus(
                requestId = "new",
                taskId = 42L,
                phase = ManualRunPhase.QUEUED,
            ),
        )
        store.updateIfCurrent(
            ManualRunStatus(
                requestId = "old",
                taskId = 42L,
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.FAILED,
            ),
        )
        assertEquals("new", store.get(42L)?.requestId)
        assertEquals(ManualRunPhase.QUEUED, store.get(42L)?.phase)
        store.clearIfCurrent(42L, "old")
        assertEquals("new", store.get(42L)?.requestId)
        store.clearIfCurrent(42L, "new")
        store.updateIfCurrent(
            ManualRunStatus(
                requestId = "new",
                taskId = 42L,
                phase = ManualRunPhase.TERMINAL,
                outcome = ManualRunOutcome.FAILED,
            ),
        )
        assertNull(store.get(42L))
    }

    @Test
    fun approvalValidationDoesNotExposeConfigOrCredentialFields() {
        val home =
            Task(1).apply {
                remoteId = "files"
                remoteType = RemoteItem.SFTP
                remotePath = "/secret/path"
                remoteRootMode = true
                localPath = "/local"
                direction = SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }
        val approval =
            (ManualTransferApproval.capture(home, null) as ManualApprovalCapture.Valid)
                .approval
        assertEquals("files:/secret/path", approval.sftpOperand)
        val encoded = approval.encode()
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("key_file"))
        assertEquals(approval, ManualTransferApproval.decode(encoded))
    }

    @Test
    fun filterCaptureUsesRulesNotTitle() {
        val approval =
            (ManualTransferApproval.capture(task(), filter()) as ManualApprovalCapture.Valid)
                .approval
        val renamed = filter().apply { title = "Renamed" }
        assertTrue(approval.compare(task(), renamed).matches)
        val addedRule =
            Filter(7L).apply {
                setFiltersRaw((filter().getFiltersRaw()) + "\n- *.bak")
            }
        assertTrue(ApprovalChange.FILTER in approval.compare(task(), addedRule).changes)
        assertTrue(filter().getFilters().isNotEmpty())
        val entries: ArrayList<FilterEntry> = filter().getFilters()
        assertTrue(entries.isNotEmpty())
    }
}
