package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.Services.StreamingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerServeCoordinatorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    private class Harness {
        val events = mutableListOf<String>()
        val stopped = mutableListOf<Intent>()
        val started = mutableListOf<Intent>()

        fun coordinator() =
            ExplorerServeCoordinator(
                stopService = { _, intent ->
                    events += "stop"
                    stopped += intent
                },
                startForegroundService = { _, intent ->
                    events += "start"
                    started += intent
                },
            )
    }

    @Test
    fun folderServeMapsAllSupportedProtocolsAndExtras() {
        val protocols =
            mapOf(
                Rclone.SERVE_PROTOCOL_HTTP to StreamingService.SERVE_HTTP,
                Rclone.SERVE_PROTOCOL_FTP to StreamingService.SERVE_FTP,
                Rclone.SERVE_PROTOCOL_DLNA to StreamingService.SERVE_DLNA,
                Rclone.SERVE_PROTOCOL_WEBDAV to StreamingService.SERVE_WEBDAV,
            )
        for ((protocol, expected) in protocols) {
            val harness = Harness()
            harness.coordinator().serveFolder(
                context = context,
                remote = remote,
                request =
                    ExplorerFolderServeRequest(
                        path = "//drive/folder",
                        startAtRoot = true,
                        protocol = protocol,
                        allowRemoteAccess = true,
                        user = "alice",
                        password = "secret",
                    ),
            )

            assertEquals(listOf("stop", "start"), harness.events)
            val stoppedIntent = harness.stopped.single()
            assertEquals(
                StreamingService::class.java.name,
                stoppedIntent.component?.className,
            )
            val intent = harness.started.single()
            assertEquals(StreamingService::class.java.name, intent.component?.className)
            assertEquals("//drive/folder", intent.getStringExtra(StreamingService.SERVE_PATH_ARG))
            assertEquals(remote, intent.getParcelableExtra<RemoteItem>(StreamingService.REMOTE_ARG))
            assertTrue(intent.getBooleanExtra(StreamingService.SERVE_ROOT_MODE, false))
            assertTrue(intent.getBooleanExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false))
            assertTrue(intent.getBooleanExtra(StreamingService.ALLOW_REMOTE_ACCESS, false))
            assertEquals("alice", intent.getStringExtra(StreamingService.AUTHENTICATION_USERNAME))
            assertEquals("secret", intent.getStringExtra(StreamingService.AUTHENTICATION_PASSWORD))
            assertEquals(expected, intent.getIntExtra(StreamingService.SERVE_PROTOCOL, -1))
        }
    }

    @Test
    fun unknownFolderServeProtocolStopsPreviousServerWithoutStarting() {
        val harness = Harness()
        harness.coordinator().serveFolder(
            context = context,
            remote = remote,
            request =
                ExplorerFolderServeRequest(
                    path = "//drive",
                    startAtRoot = false,
                    protocol = -1,
                    allowRemoteAccess = false,
                    user = "",
                    password = "",
                ),
        )

        assertEquals(listOf("stop"), harness.events)
        assertEquals(1, harness.stopped.size)
        assertTrue(harness.started.isEmpty())
    }

    @Test
    fun fileServeStopsPreviousServerAndStartsWithSelectedProtocol() {
        val harness = Harness()
        harness.coordinator().serveFile(
            context = context,
            remote = remote,
            path = "//drive/photo.txt",
            startAtRoot = true,
            serveProtocol = StreamingService.SERVE_WEBDAV,
        )

        assertEquals(listOf("stop", "start"), harness.events)
        val intent = harness.started.single()
        assertEquals("//drive/photo.txt", intent.getStringExtra(StreamingService.SERVE_PATH_ARG))
        assertEquals(remote, intent.getParcelableExtra<RemoteItem>(StreamingService.REMOTE_ARG))
        assertTrue(intent.getBooleanExtra(StreamingService.SERVE_ROOT_MODE, false))
        assertEquals(StreamingService.SERVE_WEBDAV, intent.getIntExtra(StreamingService.SERVE_PROTOCOL, -1))
        assertTrue(intent.getBooleanExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false))
        assertFalse(intent.hasExtra(StreamingService.ALLOW_REMOTE_ACCESS))
    }
}
