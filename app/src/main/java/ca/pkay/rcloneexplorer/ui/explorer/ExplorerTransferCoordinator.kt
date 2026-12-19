package ca.pkay.rcloneexplorer.ui.explorer

import android.content.Context
import android.content.Intent
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.ui.ExplorerEffect

internal enum class ExplorerPickerKind {
    DOWNLOAD,
    UPLOAD,
    SYNC,
}

internal fun explorerPickerIntent(
    context: Context,
    kind: ExplorerPickerKind,
): Intent {
    val intent = Intent(context, FilePicker::class.java)
    if (kind != ExplorerPickerKind.UPLOAD) {
        intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
    }
    return intent
}

/**
 * Owns explorer transfer side effects: launching the file picker for download,
 * upload and sync, and mapping queued effects onto ephemeral/sync work requests.
 */
@Suppress("LongParameterList")
internal class ExplorerTransferCoordinator(
    private val contextProvider: () -> Context?,
    private val remoteProvider: () -> RemoteItem?,
    private val launchPickerIntent: (ExplorerPickerKind, Context, Intent) -> Unit,
    private val enqueueDownload: (Context, RemoteItem, FileItem, String) -> Unit,
    private val enqueueUpload: (Context, RemoteItem, String, String, Boolean) -> Unit,
    private val enqueueDelete: (Context, RemoteItem, FileItem, String, Boolean) -> Unit,
    private val enqueueMove: (Context, RemoteItem, String, FileItem, String, Boolean) -> Unit,
    private val enqueueSync: (Context, Task) -> Unit,
) {
    fun launchDownloadPicker() {
        launchPicker(ExplorerPickerKind.DOWNLOAD)
    }

    fun launchUploadPicker() {
        launchPicker(ExplorerPickerKind.UPLOAD)
    }

    fun launchSyncPicker() {
        launchPicker(ExplorerPickerKind.SYNC)
    }

    fun queueDownloads(effect: ExplorerEffect.QueueDownloads) {
        val context = contextProvider() ?: return
        val remote = remoteProvider() ?: return
        for (downloadItem in effect.items) {
            enqueueDownload(context, remote, downloadItem, effect.selectedPath)
        }
    }

    fun queueUploads(effect: ExplorerEffect.QueueUploads) {
        val context = contextProvider() ?: return
        val remote = remoteProvider() ?: return
        for (uploadPath in effect.paths) {
            enqueueUpload(
                context,
                remote,
                uploadPath,
                effect.path,
                effect.startAtRoot,
            )
        }
    }

    fun queueDelete(effect: ExplorerEffect.QueueDelete) {
        val context = contextProvider() ?: return
        val remote = remoteProvider() ?: return
        for (deleteItem in effect.items) {
            enqueueDelete(
                context,
                remote,
                deleteItem,
                effect.path,
                effect.startAtRoot,
            )
        }
    }

    fun queueMove(effect: ExplorerEffect.QueueMove) {
        val context = contextProvider() ?: return
        val remote = remoteProvider() ?: return
        for (moveItem in effect.items) {
            enqueueMove(
                context,
                remote,
                effect.destinationPath,
                moveItem,
                effect.sourceParentPath,
                effect.startAtRoot,
            )
        }
    }

    fun queueSync(effect: ExplorerEffect.QueueSync) {
        val context = contextProvider() ?: return
        val remote = remoteProvider() ?: return
        val ephemeralTask =
            Task(-1).apply {
                remoteId = effect.remoteName
                remoteType = remote.type
                localPath = effect.localPath
                direction = effect.direction
                remotePath = effect.remotePath
                syncTarget = effect.syncTarget
            }
        enqueueSync(context, ephemeralTask)
    }

    private fun launchPicker(kind: ExplorerPickerKind) {
        val context = contextProvider() ?: return
        launchPickerIntent(kind, context, explorerPickerIntent(context, kind))
    }
}
