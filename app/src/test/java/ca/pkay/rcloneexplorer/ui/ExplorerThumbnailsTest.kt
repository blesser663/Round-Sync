package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExplorerThumbnailsTest {
    @Test
    fun serverUrlUsesHiddenPathAndPort() {
        assertEquals(
            "http://127.0.0.1:29180/auth/drive/folder/photo.jpg",
            serverThumbnailUrl(arrayOf("auth/drive", "29180"), "folder/photo.jpg"),
        )
    }

    @Test
    fun signatureChangesWithRemoteMetadataAndPath() {
        val remote = RemoteItem("drive", "drive")
        val item = fileItem(remote, path = "folder/photo.jpg", size = 128L, modTime = "2026-01-01T00:00:00Z")
        val signature = thumbnailSignatureFor(item, sizePx = 72)

        assertEquals("drive", signature.remoteName)
        assertEquals("folder/photo.jpg", signature.path)
        assertEquals(128L, signature.size)
        assertEquals(72, signature.sizePx)
        assertEquals(item.modTime, signature.modTime)

        val resized = fileItem(remote, path = "folder/photo.jpg", size = 256L, modTime = "2026-01-01T00:00:00Z")
        assertNotEquals(signature, thumbnailSignatureFor(resized, sizePx = 72))
        val changedPath = fileItem(remote, path = "folder/other.jpg", size = 128L, modTime = "2026-01-01T00:00:00Z")
        assertNotEquals(signature, thumbnailSignatureFor(changedPath, sizePx = 72))
        val densityChanged = thumbnailSignatureFor(item, sizePx = 96)
        assertNotEquals(signature, densityChanged)
    }

    private fun fileItem(
        remote: RemoteItem,
        path: String,
        size: Long,
        modTime: String,
    ): FileItem =
        FileItem(
            remote = remote,
            path = path,
            name = path.substringAfterLast('/'),
            size = size,
            modTime = modTime,
            mimeType = "image/jpeg",
            isDir = false,
            startAtRoot = false,
        )
}
