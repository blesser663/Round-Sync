@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LinkDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerFolderServeRequest
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerLoadingDialogHandle
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerLoadingDialogSpec
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerServeCoordinator

/** Shows the explorer's dialogs and routes their results back into [ExplorerEvent]s. */
internal class ExplorerDialogCoordinator(
    private val fragment: Fragment,
    private val remoteProvider: () -> RemoteItem?,
    private val onEvent: (ExplorerEvent) -> Unit,
    private val serveCoordinator: ExplorerServeCoordinator = ExplorerServeCoordinator(),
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
                when (which) {
                    0 -> {
                        serveCoordinator.serveFile(
                            ctx,
                            remote,
                            fileItem.path,
                            startAtRoot,
                            StreamingService.SERVE_HTTP,
                        )
                    }

                    1 -> {
                        serveCoordinator.serveFile(
                            ctx,
                            remote,
                            fileItem.path,
                            startAtRoot,
                            StreamingService.SERVE_WEBDAV,
                        )
                    }

                    else -> {
                        Unit
                    }
                }
            }
            show()
        }
    }

    fun serveFolder(request: ExplorerFolderServeRequest) {
        val ctx = fragment.context ?: return
        val remote = remoteProvider() ?: return
        serveCoordinator.serveFolder(ctx, remote, request)
    }

    fun createLoadingDialog(spec: ExplorerLoadingDialogSpec): ExplorerLoadingDialogHandle {
        val dialog =
            LoadingDialog()
                .setCanCancel(false)
                .setTitle(spec.titleRes)
                .apply {
                    spec.negativeButtonRes?.let { setNegativeButton(it) }
                }
        return object : ExplorerLoadingDialogHandle {
            override fun setNegativeListener(action: () -> Unit) {
                dialog.setOnNegativeListener { action() }
            }

            override fun show() {
                if (fragment.fragmentManager != null) {
                    dialog.show(fragment.childFragmentManager, "loading dialog")
                }
            }

            override fun dismiss() {
                Dialogs.dismissSilently(dialog)
            }
        }
    }

    fun showLinkLoadingDialog() {
        if (fragment.fragmentManager == null) return
        LoadingDialog()
            .setTitle(R.string.generating_public_link)
            .show(fragment.childFragmentManager, "loading dialog")
    }

    @Suppress("ReturnCount")
    fun showLinkResult(
        link: String?,
        onError: () -> Unit,
        onCopied: () -> Unit,
    ) {
        val ctx = fragment.context ?: return
        if (fragment.fragmentManager != null) {
            val loadingDialog =
                fragment.childFragmentManager.findFragmentByTag("loading dialog") as? DialogFragment
            Dialogs.dismissSilently(loadingDialog)
        }
        if (link == null) {
            onError()
            return
        }
        val linkDialog =
            LinkDialog()
                .setLinkUrl(link)
        if (fragment.fragmentManager != null && !fragment.childFragmentManager.isStateSaved) {
            linkDialog.show(fragment.childFragmentManager, "link dialog")
        }

        val clipboardManager =
            ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboardManager != null) {
            val clipData = ClipData.newPlainText("Copied link", link)
            clipboardManager.setPrimaryClip(clipData)
            onCopied()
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
