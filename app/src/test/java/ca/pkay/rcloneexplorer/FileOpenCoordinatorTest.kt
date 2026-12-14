package ca.pkay.rcloneexplorer

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.file.FileOpenCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FileOpenCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val coordinator = FileOpenCoordinator(context, Rclone(context))

    @Test
    fun streamIntentUsesExplicitOpenAsTypeOverMimeType() {
        val uri = Uri.parse("http://127.0.0.1:8080/file")
        val intent = coordinator.createStreamViewIntent(uri, "image/png", FileOpenCoordinator.OPEN_AS_AUDIO)
        assertEquals("audio/*", intent.type)
        assertEquals(uri, intent.data)
    }

    @Test
    fun streamIntentFallsBackToMimeTypeOrRawUri() {
        val uri = Uri.parse("http://127.0.0.1:8080/file")
        val video = coordinator.createStreamViewIntent(uri, "video/mp4", -1)
        assertEquals("video/*", video.type)
        val raw = coordinator.createStreamViewIntent(uri, "application/pdf", -1)
        assertEquals(null, raw.type)
        assertEquals(uri, raw.data)
        assertEquals(Intent.ACTION_VIEW, raw.action)
    }

    @Test
    fun allocatePortReturnsUsablePort() {
        val port = FileOpenCoordinator.allocatePort(0, false)
        assertTrue(port > 0)
    }
}
