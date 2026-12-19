package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget

internal sealed interface ExplorerEvent {
    data class ItemClicked(
        val item: FileItem,
        val position: Int,
    ) : ExplorerEvent

    data class ItemLongClicked(
        val item: FileItem,
    ) : ExplorerEvent

    data class ItemIconClicked(
        val item: FileItem,
    ) : ExplorerEvent

    data class ItemOptionsClicked(
        val item: FileItem,
    ) : ExplorerEvent

    data object BackgroundClicked : ExplorerEvent

    data class BreadcrumbClicked(
        val path: String,
    ) : ExplorerEvent

    data class SearchQueryChanged(
        val query: String,
    ) : ExplorerEvent

    data class SearchToggled(
        val queryEmpty: Boolean = true,
    ) : ExplorerEvent

    data class SearchClearClicked(
        val queryEmpty: Boolean,
    ) : ExplorerEvent

    data class SortSelected(
        val sortById: Int,
        val sortOrderId: Int,
    ) : ExplorerEvent

    data object SelectAll : ExplorerEvent

    data object CancelSelection : ExplorerEvent

    data object MoveSelected : ExplorerEvent

    data object DownloadSelected : ExplorerEvent

    data object RenameSelected : ExplorerEvent

    data object DeleteSelected : ExplorerEvent

    data class MoveRequested(
        val items: List<FileItem>,
    ) : ExplorerEvent

    data object CancelMove : ExplorerEvent

    data object ConfirmMove : ExplorerEvent

    data object Refresh : ExplorerEvent

    data class ContentChanged(
        val paths: List<String?>,
        val remoteName: String?,
    ) : ExplorerEvent

    data class CreateFolderSubmitted(
        val input: String,
    ) : ExplorerEvent

    data class RenameRequested(
        val item: FileItem,
    ) : ExplorerEvent

    data class RenameSubmitted(
        val input: String,
    ) : ExplorerEvent

    data class DeleteRequested(
        val items: List<FileItem>,
    ) : ExplorerEvent

    data class DeleteConfirmed(
        val items: List<FileItem>,
    ) : ExplorerEvent

    data class DownloadRequested(
        val items: List<FileItem>,
    ) : ExplorerEvent

    data object DownloadCancelled : ExplorerEvent

    data class DownloadDestinationSelected(
        val selectedPath: String,
    ) : ExplorerEvent

    data object UploadRequested : ExplorerEvent

    data class UploadFilesSelected(
        val paths: List<String>,
    ) : ExplorerEvent

    data class SyncRequested(
        val path: String,
    ) : ExplorerEvent

    data class SyncDirectionSelected(
        val direction: Int,
    ) : ExplorerEvent

    data class SyncDestinationSelected(
        val localPath: String,
    ) : ExplorerEvent

    data class GoToRoot(
        val isSetAsDefault: Boolean,
    ) : ExplorerEvent

    data class GoToHome(
        val isSetAsDefault: Boolean,
    ) : ExplorerEvent

    data class DirectoryLoaded(
        val path: String,
        val items: List<FileItem>?,
        val silent: Boolean,
    ) : ExplorerEvent

    data class MutationFinished(
        val pathWhenStarted: String,
        val requestId: Long,
        val mutation: ExplorerMutation = ExplorerMutation.RENAME,
        val success: Boolean = true,
    ) : ExplorerEvent

    data class EmptyTrashFinished(
        val success: Boolean,
    ) : ExplorerEvent

    data class LinkFinished(
        val link: String?,
    ) : ExplorerEvent

    data class SetDisplaySettings(
        val wrapFileNames: Boolean,
        val thumbnailsVisible: Boolean,
        val thumbnailSizeLimit: Long,
    ) : ExplorerEvent

    data object NewFolderDialogRequested : ExplorerEvent

    data object SortDialogRequested : ExplorerEvent

    data object ServeDialogRequested : ExplorerEvent

    data object GoToDialogRequested : ExplorerEvent

    data object EmptyTrashRequested : ExplorerEvent

    data object EmptyTrashConfirmed : ExplorerEvent

    data class LinkRequested(
        val path: String,
    ) : ExplorerEvent

    data class PropertiesRequested(
        val item: FileItem,
    ) : ExplorerEvent

    data class OpenAsDialogRequested(
        val item: FileItem,
    ) : ExplorerEvent

    data class OpenAsOptionSelected(
        val item: FileItem,
        val mode: ExplorerOpenMode,
    ) : ExplorerEvent

    data class FileServeRequested(
        val item: FileItem,
    ) : ExplorerEvent
}

internal sealed interface ExplorerEffect {
    data class LoadDirectory(
        val remoteName: String,
        val path: String,
        val startAtRoot: Boolean,
        val silent: Boolean,
        val requestId: Long,
    ) : ExplorerEffect

    data object CancelListing : ExplorerEffect

    data object CloseFab : ExplorerEffect

    data class ReplaceBreadcrumbs(
        val breadcrumbs: List<ExplorerBreadcrumb>,
    ) : ExplorerEffect

    data class SaveSortOrder(
        val sortOrder: Int,
    ) : ExplorerEffect

    data class SaveGoToPreference(
        val startAtRoot: Boolean,
        val isSetAsDefault: Boolean,
    ) : ExplorerEffect

    data object ShowSearch : ExplorerEffect

    data object HideSearch : ExplorerEffect

    data class SetSearchQuery(
        val query: String,
    ) : ExplorerEffect

    data object HideSearchKeyboard : ExplorerEffect

    data object ShowDirectoryError : ExplorerEffect

    data object ShowLocalStorageUnavailable : ExplorerEffect

    data object ShowNewFolderDialog : ExplorerEffect

    data class ShowSortDialog(
        val sortOrder: Int,
    ) : ExplorerEffect

    data class ShowRenameDialog(
        val itemName: String,
    ) : ExplorerEffect

    data object ShowServeDialog : ExplorerEffect

    data object ShowGoToDialog : ExplorerEffect

    data object ShowEmptyTrashDialog : ExplorerEffect

    data object EmptyTrash : ExplorerEffect

    data class GenerateLink(
        val path: String,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class ShowLinkResult(
        val link: String?,
    ) : ExplorerEffect

    data class ShowDeleteDialog(
        val items: List<FileItem>,
    ) : ExplorerEffect

    data class QueueDelete(
        val items: List<FileItem>,
        val path: String,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class ShowFileProperties(
        val item: FileItem,
    ) : ExplorerEffect

    data class ShowOpenAsDialog(
        val item: FileItem,
    ) : ExplorerEffect

    data class ShowFileServeDialog(
        val item: FileItem,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class ShowFileMenu(
        val item: FileItem,
    ) : ExplorerEffect

    data class MakeDirectory(
        val newPath: String,
        val pathWhenStarted: String,
        val requestId: Long,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class RenameFile(
        val oldPath: String,
        val newPath: String,
        val pathWhenStarted: String,
        val requestId: Long,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data object LaunchDownloadPicker : ExplorerEffect

    data class QueueDownloads(
        val items: List<FileItem>,
        val selectedPath: String,
    ) : ExplorerEffect

    data object LaunchUploadPicker : ExplorerEffect

    data class QueueUploads(
        val paths: List<String>,
        val path: String,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class ShowSyncDialog(
        val path: String,
    ) : ExplorerEffect

    data object LaunchSyncPicker : ExplorerEffect

    data class QueueSync(
        val remoteName: String,
        val localPath: String,
        val direction: Int,
        val remotePath: String,
        val syncTarget: SyncRemoteTarget? = null,
    ) : ExplorerEffect

    data class QueueMove(
        val items: List<FileItem>,
        val destinationPath: String,
        val sourceParentPath: String,
        val startAtRoot: Boolean = false,
    ) : ExplorerEffect

    data class OpenFile(
        val item: FileItem,
        val mode: ExplorerOpenMode = ExplorerOpenMode.DEFAULT,
    ) : ExplorerEffect

    data class ShowToast(
        val toast: ExplorerToast,
    ) : ExplorerEffect
}
