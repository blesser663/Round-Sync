package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerToast

/** State transitions and effects for delete, transfer, sync and move confirmation actions. */
internal class ExplorerActionController(
    private val state: ExplorerStateStore,
    private val effects: ExplorerEffectDispatcher,
) {
    fun requestDelete(items: List<FileItem>) {
        if (items.isEmpty()) return
        effects.send(ExplorerEffect.ShowDeleteDialog(items.toList()))
    }

    fun confirmDelete(items: List<FileItem>) {
        val snapshot = state.current()
        state.set(snapshot.copy(selectedItems = emptyList()))
        if (items.isNotEmpty()) {
            effects.send(
                ExplorerEffect.QueueDelete(
                    items = items.toList(),
                    path = snapshot.currentPath,
                    startAtRoot = snapshot.startAtRoot,
                ),
            )
        }
        effects.send(ExplorerEffect.ShowToast(ExplorerToast.DELETING_INFO))
    }

    fun requestDownload(items: List<FileItem>) {
        if (items.isEmpty()) return
        state.update { it.copy(downloadList = items.toList()) }
        effects.send(ExplorerEffect.LaunchDownloadPicker)
    }

    fun clearDownloadList() {
        val snapshot = state.current()
        if (snapshot.downloadList.isEmpty()) return
        state.set(snapshot.copy(downloadList = emptyList()))
    }

    fun completeDownload(selectedPath: String) {
        val snapshot = state.current()
        val downloads = snapshot.downloadList
        state.set(
            snapshot.copy(
                selectedItems = emptyList(),
                downloadList = emptyList(),
            ),
        )
        if (downloads.isNotEmpty()) {
            effects.send(ExplorerEffect.QueueDownloads(downloads, selectedPath))
        }
    }

    fun queueUploads(paths: List<String>) {
        if (paths.isEmpty()) return
        val snapshot = state.current()
        effects.send(
            ExplorerEffect.QueueUploads(
                paths.toList(),
                snapshot.currentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
    }

    fun requestSync(path: String) {
        val snapshot = state.current()
        val target =
            ExplorerLogic.syncTarget(snapshot.remoteName, path, snapshot.startAtRoot)
                ?: return
        state.set(
            snapshot.copy(
                syncRemotePath = path,
                syncTarget = target,
            ),
        )
        effects.send(ExplorerEffect.ShowSyncDialog(path))
    }

    fun selectSyncDirection(direction: Int) {
        state.update { it.copy(syncDirection = direction) }
        effects.send(ExplorerEffect.LaunchSyncPicker)
    }

    fun completeSync(localPath: String) {
        val snapshot = state.current()
        val remotePath = snapshot.syncRemotePath ?: return
        val target =
            snapshot.syncTarget
                ?.takeIf { it.isValid() && it.remoteName == snapshot.remoteName }
                ?: return
        effects.send(
            ExplorerEffect.QueueSync(
                remoteName = snapshot.remoteName,
                localPath = localPath,
                direction = snapshot.syncDirection,
                remotePath = remotePath,
                syncTarget = target,
            ),
        )
    }

    fun confirmMove() {
        val snapshot = state.current()
        if (!snapshot.moveConfirmEnabled) return
        val items = snapshot.moveItems.toList()
        state.set(
            snapshot.copy(
                selectedItems = emptyList(),
                moveMode = false,
                moveItems = emptyList(),
                moveStartPath = null,
            ),
        )
        if (items.isEmpty()) {
            effects.send(ExplorerEffect.ShowToast(ExplorerToast.MOVE_FAILED))
            return
        }
        val sourceParentPath =
            ExplorerLogic.movedItemSourceParentPath(items.first(), snapshot.remoteName)
        effects.send(
            ExplorerEffect.QueueMove(
                items = items,
                destinationPath = snapshot.currentPath,
                sourceParentPath = sourceParentPath,
                startAtRoot = snapshot.startAtRoot,
            ),
        )
        effects.send(ExplorerEffect.ShowToast(ExplorerToast.MOVING_INFO))
    }
}
