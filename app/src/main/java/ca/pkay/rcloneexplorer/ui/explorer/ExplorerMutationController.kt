package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerMutation
import ca.pkay.rcloneexplorer.ui.ExplorerToast

/** Serializes folder creation and rename requests and resolves their completions. */
@Suppress("LongParameterList")
internal class ExplorerMutationController(
    private val queue: ExplorerMutationQueue,
    private val ids: ExplorerRequestIds,
    private val store: ExplorerDirectoryStore,
    private val state: ExplorerStateStore,
    private val effects: ExplorerEffectDispatcher,
    private val reloadCurrent: (silent: Boolean) -> Unit,
) {
    fun createFolder(input: String) {
        val snapshot = state.current()
        val newPath =
            ExplorerLogic.newDirectoryPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            ) ?: return
        val requestId = ids.next()
        val effect =
            ExplorerEffect.MakeDirectory(
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                requestId = requestId,
                startAtRoot = snapshot.startAtRoot,
            )
        state.set(snapshot.copy(loading = true, directoryError = null))
        enqueueMutation(effect, ExplorerMutation.MAKE_DIRECTORY, snapshot.currentPath, requestId)
    }

    fun requestRename(item: FileItem) {
        state.update { it.copy(renameItem = item) }
        effects.send(ExplorerEffect.ShowRenameDialog(item.name))
    }

    fun submitRename(input: String) {
        val snapshot = state.current()
        val item = snapshot.renameItem ?: return
        if (item.name == input) return
        val newPath =
            ExplorerLogic.renameTargetPath(
                snapshot.remoteName,
                snapshot.currentPath,
                input,
                snapshot.startAtRoot,
            )
        val requestId = ids.next()
        val effect =
            ExplorerEffect.RenameFile(
                oldPath = item.path,
                newPath = newPath,
                pathWhenStarted = snapshot.currentPath,
                requestId = requestId,
                startAtRoot = snapshot.startAtRoot,
            )
        state.set(
            snapshot.copy(
                selectedItems = emptyList(),
                renameItem = null,
                loading = true,
                directoryError = null,
            ),
        )
        enqueueMutation(effect, ExplorerMutation.RENAME, snapshot.currentPath, requestId)
    }

    fun onMutationFinished(event: ExplorerEvent.MutationFinished) {
        queue.finish(event.requestId) ?: return
        val toast =
            when (event.mutation) {
                ExplorerMutation.RENAME -> {
                    if (event.success) ExplorerToast.FILE_RENAMED else ExplorerToast.RENAME_FAILED
                }

                ExplorerMutation.MAKE_DIRECTORY -> {
                    if (event.success) {
                        ExplorerToast.FOLDER_CREATED
                    } else {
                        ExplorerToast.FOLDER_CREATION_FAILED
                    }
                }
            }
        effects.send(ExplorerEffect.ShowToast(toast))
        val snapshot = state.current()
        if (event.pathWhenStarted != snapshot.currentPath) {
            store.removePathFromCache(event.pathWhenStarted)
        } else {
            reloadCurrent(true)
        }
        startNextQueuedMutation()
    }

    private fun enqueueMutation(
        effect: ExplorerEffect,
        mutation: ExplorerMutation,
        pathWhenStarted: String,
        requestId: Long,
    ) {
        val pending = PendingExplorerMutation(effect, mutation, pathWhenStarted, requestId)
        queue.enqueue(pending) { effects.send(it) }
    }

    private fun startNextQueuedMutation() {
        val next = queue.takeNext() ?: return
        if (next.pathWhenStarted == state.current().currentPath) {
            state.set(state.current().copy(loading = true))
        }
        effects.send(next.effect)
    }
}
