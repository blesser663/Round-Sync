package ca.pkay.rcloneexplorer.activities

import android.os.Bundle
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharingUploadStateStoreTest {
    private val remote = RemoteItem("drive", "drive")

    @Test
    fun saveAndRestoreRoundTripsQueuedFilesAndPendingDestination() {
        val state =
            SharingUploadState(
                uploadList = listOf("/cache/one.jpg", "/cache/two.jpg"),
                isDataReady = true,
                pendingRemote = remote,
                pendingTargetPath = "/photos/2024",
                pendingTargetRootMode = true,
            )
        val bundle = Bundle()
        SharingUploadStateStore.save(bundle, state)

        val restored = SharingUploadStateStore.restore(bundle)
        assertEquals(state, restored)
        assertTrue(restored.hasPendingUpload)
    }

    @Test
    fun missingBundleUsesEmptyDefaults() {
        val restored = SharingUploadStateStore.restore(null)

        assertEquals(emptyList<String>(), restored.uploadList)
        assertFalse(restored.isDataReady)
        assertNull(restored.pendingRemote)
        assertNull(restored.pendingTargetPath)
        assertFalse(restored.pendingTargetRootMode)
        assertFalse(restored.hasPendingUpload)
    }

    @Test
    fun pendingDestinationRestoresWithoutUploadListKeyButDataReadyResets() {
        val bundle = Bundle()
        bundle.putBoolean("ca.pkay.rcexplorer.SharingActivity.DATA_READY", true)
        bundle.putParcelable("ca.pkay.rcexplorer.SharingActivity.PENDING_REMOTE", remote)
        bundle.putString("ca.pkay.rcexplorer.SharingActivity.PENDING_TARGET_PATH", "/folder")

        val restored = SharingUploadStateStore.restore(bundle)
        assertEquals(emptyList<String>(), restored.uploadList)
        assertFalse(restored.isDataReady)
        assertEquals(remote, restored.pendingRemote)
        assertEquals("/folder", restored.pendingTargetPath)
        assertTrue(restored.hasPendingUpload)
    }

    @Test
    fun pendingUploadRequiresBothRemoteAndTargetPath() {
        assertFalse(SharingUploadState(pendingRemote = remote).hasPendingUpload)
        assertFalse(SharingUploadState(pendingTargetPath = "/folder").hasPendingUpload)
    }
}
