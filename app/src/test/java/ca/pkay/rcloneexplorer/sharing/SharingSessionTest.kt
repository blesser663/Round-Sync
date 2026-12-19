package ca.pkay.rcloneexplorer.sharing

import android.os.Bundle
import ca.pkay.rcloneexplorer.Activities.SharingUploadState
import ca.pkay.rcloneexplorer.Activities.SharingUploadStateStore
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharingSessionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val remote = RemoteItem("drive", "local")

    @Test
    fun restoreUsesSavedNamesAndFallsBackToFileNames() {
        val bundle =
            Bundle().apply {
                SharingUploadStateStore.save(
                    this,
                    SharingUploadState(
                        uploadList = listOf("/cache/one.txt", "/cache/two.txt"),
                        isDataReady = true,
                        pendingRemote = remote,
                        pendingTargetPath = "/photos",
                        pendingTargetRootMode = true,
                    ),
                )
                putStringArrayList(
                    "ca.pkay.rcexplorer.SharingActivity.UPLOAD_NAMES",
                    arrayListOf("custom.jpg", ""),
                )
            }
        val session = SharingSession()

        session.restore(bundle)

        assertEquals(listOf("/cache/one.txt", "/cache/two.txt"), session.uploadList)
        assertEquals(
            listOf("/cache/one.txt" to "custom.jpg", "/cache/two.txt" to "two.txt"),
            session.buildUploadQueue(),
        )
        assertEquals(remote, session.pendingUploadRemote)
        assertEquals("/photos", session.pendingUploadPath)
        assertTrue(session.pendingUploadRootMode)
        assertTrue(session.isDataReady)
    }

    @Test
    fun saveRoundTripsNamesAndPendingDestination() {
        val session = SharingSession()
        session.acceptCopiedFiles(listOf(StagedShareFile("/cache/a.jpg", "renamed.jpg")))
        session.setPendingUpload(remote, "/dest", true)
        val outState = Bundle()

        session.saveInstanceState(outState)

        assertEquals(
            arrayListOf("renamed.jpg"),
            outState.getStringArrayList("ca.pkay.rcexplorer.SharingActivity.UPLOAD_NAMES"),
        )
        val restored = SharingSession().apply { restore(outState) }
        assertEquals(session.uploadList, restored.uploadList)
        assertEquals(session.buildUploadQueue(), restored.buildUploadQueue())
        assertEquals(remote, restored.pendingUploadRemote)
        assertEquals("/dest", restored.pendingUploadPath)
        assertTrue(restored.pendingUploadRootMode)
        assertTrue(restored.isDataReady)
    }

    @Test
    fun clearPendingUploadResetsDestinationAndRootMode() {
        val session = SharingSession()
        session.setPendingUpload(remote, "/dest", true)

        session.clearPendingUpload()

        assertNull(session.pendingUploadRemote)
        assertNull(session.pendingUploadPath)
        assertFalse(session.pendingUploadRootMode)
    }

    @Test
    fun stagedRegistryClaimsQueuedFileAndDiscardsOnlyUnqueuedFiles() {
        val storage = RecordingShareStorage(tempFolder.newFolder("registry"))
        val registry = StagedFileRegistry(storage)
        val claimed = storage.createStagingFileForTest("claimed.txt")
        val unqueued = storage.createStagingFileForTest("unqueued.txt")
        registry.track(claimed)
        registry.track(unqueued)

        assertTrue(registry.claim(claimed.absolutePath))
        assertFalse(registry.claim(claimed.absolutePath))
        registry.discardUnqueued()

        assertTrue(claimed.exists())
        assertFalse(unqueued.exists())
        assertTrue(storage.active.contains(claimed.absolutePath))
        assertFalse(storage.active.contains(unqueued.absolutePath))

        registry.discard(claimed)
        assertFalse(claimed.exists())
        assertTrue(storage.active.isEmpty())
    }

    @Test
    fun stagedRegistryFallsBackToLegacyCleanupAndRestoresActiveOwnership() {
        val storage = RecordingShareStorage(tempFolder.newFolder("legacy"))
        storage.ownsFiles = false
        val registry = StagedFileRegistry(storage)
        val legacy = storage.createStagingFileForTest("legacy.txt")
        registry.restore(listOf(legacy.absolutePath))
        assertTrue(storage.active.contains(legacy.absolutePath))

        registry.track(legacy)
        registry.discardUnqueued()

        assertFalse(legacy.exists())
        assertEquals(listOf(legacy.absolutePath), storage.deletedLegacy)
        assertTrue(storage.active.isEmpty())
    }
}
