package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerTransferCoordinatorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String = "//drive/$name",
    ) = FileItem(remote, path, name, 10, "2026-06-01T00:00:00Z", "text/plain", false, false)

    private class Harness(
        context: Context,
    ) {
        var contextProvider: Context? = context
        var remoteItem: RemoteItem? = RemoteItem("drive", "drive")
        val pickerLaunches = mutableListOf<Pair<ExplorerPickerKind, Intent>>()
        val downloads = mutableListOf<List<Any>>()
        val uploads = mutableListOf<List<Any>>()
        val deletes = mutableListOf<List<Any>>()
        val moves = mutableListOf<List<Any>>()
        val syncs = mutableListOf<Task>()
        var pickerContext: Context? = null

        fun coordinator(): ExplorerTransferCoordinator =
            ExplorerTransferCoordinator(
                contextProvider = { contextProvider },
                remoteProvider = { remoteItem },
                launchPickerIntent = { kind, ctx, intent ->
                    pickerContext = ctx
                    pickerLaunches += kind to intent
                },
                enqueueDownload = { ctx, remote, item, path ->
                    downloads += listOf(ctx, remote, item, path)
                },
                enqueueUpload = { ctx, remote, path, target, startAtRoot ->
                    uploads += listOf(ctx, remote, path, target, startAtRoot)
                },
                enqueueDelete = { ctx, remote, item, path, startAtRoot ->
                    deletes += listOf(ctx, remote, item, path, startAtRoot)
                },
                enqueueMove = { ctx, remote, destination, item, source, startAtRoot ->
                    moves += listOf(ctx, remote, destination, item, source, startAtRoot)
                },
                enqueueSync = { _, task ->
                    syncs += task
                },
            )
    }

    @Test
    fun downloadAndSyncPickersRequestDestinationWhileUploadDoesNot() {
        val harness = Harness(context)
        val coordinator = harness.coordinator()

        coordinator.launchDownloadPicker()
        coordinator.launchUploadPicker()
        coordinator.launchSyncPicker()

        assertEquals(
            listOf(
                ExplorerPickerKind.DOWNLOAD,
                ExplorerPickerKind.UPLOAD,
                ExplorerPickerKind.SYNC,
            ),
            harness.pickerLaunches.map { it.first },
        )
        harness.pickerLaunches.forEach { (_, intent) ->
            assertEquals(FilePicker::class.java.name, intent.component?.className)
        }
        val downloadIntent = harness.pickerLaunches[0].second
        val uploadIntent = harness.pickerLaunches[1].second
        val syncIntent = harness.pickerLaunches[2].second
        assertTrue(downloadIntent.getBooleanExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, false))
        assertFalse(uploadIntent.getBooleanExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, false))
        assertTrue(syncIntent.getBooleanExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, false))
        assertEquals(context, harness.pickerContext)
    }

    @Test
    fun nullContextSuppressesPickerLaunchAndQueueing() {
        val harness = Harness(context)
        harness.contextProvider = null
        val coordinator = harness.coordinator()

        coordinator.launchDownloadPicker()
        coordinator.queueDownloads(ExplorerEffect.QueueDownloads(listOf(file("a.txt")), "//drive"))
        coordinator.queueUploads(ExplorerEffect.QueueUploads(listOf("/tmp/a"), "//drive"))
        coordinator.queueDelete(ExplorerEffect.QueueDelete(listOf(file("a.txt")), "//drive"))
        coordinator.queueMove(
            ExplorerEffect.QueueMove(
                listOf(file("a.txt")),
                destinationPath = "//drive/x",
                sourceParentPath = "//drive",
            ),
        )
        coordinator.queueSync(
            ExplorerEffect.QueueSync(
                remoteName = "drive",
                localPath = "/tmp",
                direction = 1,
                remotePath = "//drive",
            ),
        )

        assertTrue(harness.pickerLaunches.isEmpty())
        assertTrue(harness.downloads.isEmpty())
        assertTrue(harness.uploads.isEmpty())
        assertTrue(harness.deletes.isEmpty())
        assertTrue(harness.moves.isEmpty())
        assertTrue(harness.syncs.isEmpty())
    }

    @Test
    fun queueDownloadsMapsEveryItemToSelectedPath() {
        val harness = Harness(context)
        val first = file("a.txt")
        val second = file("b.txt")
        harness.coordinator().queueDownloads(
            ExplorerEffect.QueueDownloads(listOf(first, second), "/tmp/downloads"),
        )

        assertEquals(2, harness.downloads.size)
        assertEquals(listOf(context, remote, first, "/tmp/downloads"), harness.downloads[0])
        assertEquals(listOf(context, remote, second, "/tmp/downloads"), harness.downloads[1])
    }

    @Test
    fun queueUploadsMapsPathsAndRootFlag() {
        val harness = Harness(context)
        harness.coordinator().queueUploads(
            ExplorerEffect.QueueUploads(
                paths = listOf("/tmp/a", "/tmp/b"),
                path = "//drive/folder",
                startAtRoot = true,
            ),
        )

        assertEquals(2, harness.uploads.size)
        assertEquals(
            listOf(context, remote, "/tmp/a", "//drive/folder", true),
            harness.uploads[0],
        )
        assertEquals(
            listOf(context, remote, "/tmp/b", "//drive/folder", true),
            harness.uploads[1],
        )
    }

    @Test
    fun queueDeleteMapsItemsPathAndRootFlag() {
        val harness = Harness(context)
        val item = file("a.txt")
        harness.coordinator().queueDelete(
            ExplorerEffect.QueueDelete(
                items = listOf(item),
                path = "//drive/folder",
                startAtRoot = true,
            ),
        )

        assertEquals(
            listOf(listOf(context, remote, item, "//drive/folder", true)),
            harness.deletes,
        )
    }

    @Test
    fun queueMoveMapsDestinationSourceAndRootFlag() {
        val harness = Harness(context)
        val item = file("a.txt")
        harness.coordinator().queueMove(
            ExplorerEffect.QueueMove(
                items = listOf(item),
                destinationPath = "//drive/destination",
                sourceParentPath = "//drive/source",
                startAtRoot = true,
            ),
        )

        assertEquals(
            listOf(
                listOf(
                    context,
                    remote,
                    "//drive/destination",
                    item,
                    "//drive/source",
                    true,
                ),
            ),
            harness.moves,
        )
    }

    @Test
    fun queueSyncBuildsEphemeralTaskWithSyncTarget() {
        val harness = Harness(context)
        val target = SyncRemoteTarget.create("drive", true, listOf("folder"))
        harness.coordinator().queueSync(
            ExplorerEffect.QueueSync(
                remoteName = "drive",
                localPath = "/tmp/sync",
                direction = 2,
                remotePath = "//drive/folder",
                syncTarget = target,
            ),
        )

        val task = harness.syncs.single()
        assertEquals(-1L, task.id)
        assertEquals("drive", task.remoteId)
        assertEquals(remote.type, task.remoteType)
        assertEquals("/tmp/sync", task.localPath)
        assertEquals(2, task.direction)
        assertEquals("//drive/folder", task.remotePath)
        assertEquals(target, task.syncTarget)
    }
}
