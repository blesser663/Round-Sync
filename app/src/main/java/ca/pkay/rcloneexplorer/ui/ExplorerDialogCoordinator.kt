@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartForegroundService

/** Shows the explorer's dialogs and routes their results back into [ExplorerEvent]s. */
internal class ExplorerDialogCoordinator(
    private val fragment: Fragment,
    private val remoteProvider: () -> RemoteItem?,
    private val onEvent: (ExplorerEvent) -> Unit,
) {
    fun showNewFolderDialog() {
        if (fragment.fragmentManager == null) return
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setTag("new dir")
            .setHint(R.string.hint_new_folder)
            .show(fragment.childFragmentManager, "input dialog")
    }

    fun showRenameDialog(itemName: String) {
        if (fragment.fragmentManager == null) return
        InputDialog()
            .setTitle(R.string.rename_file)
            .setMessage(R.string.type_new_file_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setFilledText(itemName)
            .setTag("rename file")
            .show(fragment.childFragmentManager, "input dialog")
    }

    fun showSortDialog(sortOrder: Int) {
        if (fragment.fragmentManager == null) return
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
            .show(fragment.childFragmentManager, "sort dialog")
    }

    fun showServeDialog() {
        if (fragment.fragmentManager == null) return
        ServeDialog().show(fragment.childFragmentManager, "serve dialog")
    }

    fun showGoToDialog() {
        if (fragment.fragmentManager == null) return
        GoToDialog().show(fragment.childFragmentManager, "go to dialog")
    }

    fun showOpenAsDialog(fileItem: FileItem) {
        if (fragment.fragmentManager == null) return
        OpenAsDialog()
            .setFileItem(fileItem)
            .show(fragment.childFragmentManager, "open as")
    }

    fun showFileProperties(fileItem: FileItem) {
        if (fragment.fragmentManager == null) return
        val remote = remoteProvider() ?: return
        val filePropertiesDialog =
            FilePropertiesDialog()
                .setFile(fileItem)
                .setRemote(remote)
        if (remote.isCrypt) {
            filePropertiesDialog.withHashCalculations(false)
        }
        filePropertiesDialog.show(fragment.childFragmentManager, "file properties")
    }

    fun showEmptyTrashDialog() {
        if (!fragment.isAdded) return
        val ctx = fragment.context ?: return
        AlertDialog
            .Builder(ctx)
            .setMessage(R.string.empty_trash_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                onEvent(ExplorerEvent.EmptyTrashConfirmed)
            }.show()
    }

    fun showDeleteDialog(deleteList: List<FileItem>) {
        if (!fragment.isAdded) return
        val ctx = fragment.context ?: return
        val title =
            fragment.resources.getQuantityString(
                R.plurals.delete_x_items,
                deleteList.size,
                deleteList.size,
            )
        val builder = AlertDialog.Builder(ctx)
        builder
            .setTitle(title)
            .setNegativeButton(fragment.getString(R.string.cancel), null)
            .setPositiveButton(fragment.getString(R.string.delete)) { _, _ ->
                onEvent(ExplorerEvent.DeleteConfirmed(deleteList))
            }
        if (deleteList.size == 1) {
            builder.setMessage(fragment.getString(R.string.name_will_be_deleted, deleteList[0].name))
        }
        builder.create().show()
    }

    @Suppress("ReturnCount")
    fun showFileServeDialog(
        fileItem: FileItem,
        startAtRoot: Boolean,
    ) {
        if (!fragment.isAdded) return
        val ctx = fragment.context ?: return
        val remote = remoteProvider() ?: return
        val serveOptions = fragment.resources.getStringArray(R.array.serve_options)
        AlertDialog.Builder(ctx).apply {
            setTitle(R.string.pick_a_protocol)
            setItems(serveOptions) { _, which ->
                val intent = Intent(ctx, StreamingService::class.java)
                when (which) {
                    0 -> {
                        intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                        intent.putExtra(StreamingService.REMOTE_ARG, remote)
                        intent.putExtra(StreamingService.SERVE_ROOT_MODE, startAtRoot)
                        intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
                        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    }

                    1 -> {
                        intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                        intent.putExtra(StreamingService.REMOTE_ARG, remote)
                        intent.putExtra(StreamingService.SERVE_ROOT_MODE, startAtRoot)
                        intent.putExtra(
                            StreamingService.SERVE_PROTOCOL,
                            StreamingService.SERVE_WEBDAV,
                        )
                        intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                    }

                    else -> {
                        return@setItems
                    }
                }
                // GH-87: Release old server
                ctx.stopService(Intent(ctx, StreamingService::class.java))
                tryStartForegroundService(ctx, intent)
            }
            show()
        }
    }

    fun showSyncDialog() {
        if (!fragment.isAdded) return
        val ctx = fragment.context ?: return
        val options = fragment.resources.getStringArray(R.array.sync_direction_options)
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.select_sync_direction)
            .setItems(options) { _, which ->
                val direction = ExplorerLogic.syncDirectionForOption(which)
                onEvent(ExplorerEvent.SyncDirectionSelected(direction))
            }.show()
    }
}
