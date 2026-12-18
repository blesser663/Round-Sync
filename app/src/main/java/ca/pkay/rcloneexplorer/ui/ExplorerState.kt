@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import android.util.Base64
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.util.LargeParcel
import java.security.SecureRandom
import java.util.ArrayList
import java.util.Objects

/** Root-level explorer chrome mode derived from selection and move state. */
internal enum class ExplorerChromeMode {
    NORMAL,
    SELECTION,
    MOVE,
}

internal data class ExplorerBreadcrumb(
    val title: String,
    val path: String,
)

internal enum class ExplorerOpenMode {
    DEFAULT,
    TEXT,
    IMAGE,
    AUDIO,
    VIDEO,
}

internal enum class ExplorerMutation {
    MAKE_DIRECTORY,
    RENAME,
}

internal enum class ExplorerToast {
    FILE_RENAMED,
    RENAME_FAILED,
    FOLDER_CREATED,
    FOLDER_CREATION_FAILED,
    DELETING_INFO,
    MOVING_INFO,
    MOVE_FAILED,
    TRASH_EMPTIED,
    TRASH_EMPTY_FAILED,
}

internal enum class ExplorerDirectoryError {
    GENERIC,
    LOCAL_STORAGE_UNAVAILABLE,
}

/** Immutable state rendered by the Compose explorer and reflected by ExplorerChrome. */
internal data class ExplorerUiState(
    val remoteName: String = "",
    val remoteDisplayName: String = "",
    val currentPath: String = "",
    val pathStack: List<String> = emptyList(),
    val breadcrumbs: List<ExplorerBreadcrumb> = emptyList(),
    val items: List<FileItem> = emptyList(),
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val directoryError: ExplorerDirectoryError? = null,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val searchMode: Boolean = false,
    val searchString: String? = null,
    val selectedItems: List<FileItem> = emptyList(),
    val moveMode: Boolean = false,
    val moveItems: List<FileItem> = emptyList(),
    val moveStartPath: String? = null,
    val renameItem: FileItem? = null,
    val downloadList: List<FileItem> = emptyList(),
    val syncRemotePath: String? = null,
    val syncTarget: SyncRemoteTarget? = null,
    val syncDirection: Int = 0,
    val startAtRoot: Boolean = false,
    val wrapFileNames: Boolean = true,
    val thumbnailsVisible: Boolean = false,
    val thumbnailSizeLimit: Long = SettingsSnapshot().thumbnailSizeLimit,
    val scrollPosition: Int? = null,
    val scrollOffset: Int = 0,
    val scrollToken: Int = 0,
) {
    val hasSelection: Boolean
        get() = selectedItems.isNotEmpty()

    val chromeMode: ExplorerChromeMode
        get() =
            when {
                moveMode -> ExplorerChromeMode.MOVE
                selectedItems.isNotEmpty() -> ExplorerChromeMode.SELECTION
                else -> ExplorerChromeMode.NORMAL
            }

    val renameEnabled: Boolean
        get() = selectedItems.size <= 1

    val moveConfirmEnabled: Boolean
        get() = initialized && !loading && directoryError == null

    val showEmptyState: Boolean
        get() = initialized && items.isEmpty()

    /**
     * FileItem equality only covers identity (remote, path, name), while the
     * explorer rows render metadata such as size, mod time and MIME type. Keep
     * state emissions distinct when a listing refreshes that metadata.
     */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExplorerUiState) return false
        return sameLocationAndContent(other) &&
            sameSearchAndSelection(other) &&
            sameTransferAndSync(other) &&
            sameDisplaySettings(other)
    }

    private fun sameLocationAndContent(other: ExplorerUiState): Boolean =
        remoteName == other.remoteName &&
            remoteDisplayName == other.remoteDisplayName &&
            currentPath == other.currentPath &&
            pathStack == other.pathStack &&
            breadcrumbs == other.breadcrumbs &&
            sameItemContent(items, other.items) &&
            initialized == other.initialized &&
            loading == other.loading &&
            directoryError == other.directoryError

    private fun sameSearchAndSelection(other: ExplorerUiState): Boolean =
        sortOrder == other.sortOrder &&
            searchMode == other.searchMode &&
            searchString == other.searchString &&
            selectedItems == other.selectedItems &&
            moveMode == other.moveMode &&
            moveItems == other.moveItems &&
            moveStartPath == other.moveStartPath &&
            renameItem == other.renameItem

    private fun sameTransferAndSync(other: ExplorerUiState): Boolean =
        downloadList == other.downloadList &&
            syncRemotePath == other.syncRemotePath &&
            syncTarget == other.syncTarget &&
            syncDirection == other.syncDirection

    private fun sameDisplaySettings(other: ExplorerUiState): Boolean =
        startAtRoot == other.startAtRoot &&
            wrapFileNames == other.wrapFileNames &&
            thumbnailsVisible == other.thumbnailsVisible &&
            thumbnailSizeLimit == other.thumbnailSizeLimit &&
            scrollPosition == other.scrollPosition &&
            scrollOffset == other.scrollOffset &&
            scrollToken == other.scrollToken

    override fun hashCode(): Int =
        Objects.hash(
            remoteName,
            remoteDisplayName,
            currentPath,
            pathStack,
            breadcrumbs,
            itemContentHash(items),
            initialized,
            loading,
            directoryError,
            sortOrder,
            searchMode,
            searchString,
            itemIdentityListHash(selectedItems),
            moveMode,
            itemIdentityListHash(moveItems),
            moveStartPath,
            itemIdentityHash(renameItem),
            itemIdentityListHash(downloadList),
            syncRemotePath,
            syncTarget,
            syncDirection,
            startAtRoot,
            wrapFileNames,
            thumbnailsVisible,
            thumbnailSizeLimit,
            scrollPosition,
            scrollOffset,
            scrollToken,
        )

    private companion object {
        fun sameItemContent(
            left: List<FileItem>,
            right: List<FileItem>,
        ): Boolean =
            left === right ||
                (
                    left.size == right.size &&
                        left.indices.all { index ->
                            sameFileContent(left[index], right[index])
                        }
                )

        fun sameFileContent(
            left: FileItem,
            right: FileItem,
        ): Boolean =
            left === right ||
                (
                    left.name == right.name &&
                        left.path == right.path &&
                        left.remote?.name == right.remote?.name &&
                        left.remote?.type == right.remote?.type &&
                        left.modTime == right.modTime &&
                        left.size == right.size &&
                        left.humanReadableModTime == right.humanReadableModTime &&
                        left.humanReadableSize == right.humanReadableSize &&
                        left.mimeType == right.mimeType &&
                        left.isDir == right.isDir
                )

        fun itemIdentityHash(item: FileItem?): Int =
            item?.let { Objects.hash(it.remote?.name, it.remote?.type, it.path, it.name) } ?: 0

        fun itemIdentityListHash(items: List<FileItem>): Int {
            var result = 1
            items.forEach { item ->
                result = 31 * result + itemIdentityHash(item)
            }
            return result
        }

        fun itemContentHash(items: List<FileItem>): Int {
            var result = 1
            items.forEach { item ->
                result =
                    31 * result +
                    Objects.hash(
                        item.name,
                        item.path,
                        item.remote?.name,
                        item.remote?.type,
                        item.modTime,
                        item.size,
                        item.humanReadableModTime,
                        item.humanReadableSize,
                        item.mimeType,
                        item.isDir,
                    )
            }
            return result
        }
    }
}

internal data class ExplorerRestoredState(
    val path: String?,
    val items: List<FileItem>?,
    val searchMode: Boolean = false,
    val searchString: String? = null,
    val renameItem: FileItem? = null,
    val selectedItems: List<FileItem> = emptyList(),
    val moveMode: Boolean = false,
    val startAtRoot: Boolean = false,
    val downloadList: List<FileItem> = emptyList(),
    val moveStartPath: String? = null,
    val syncDirection: Int = -1,
    val syncRemotePath: String? = null,
    val syncTarget: SyncRemoteTarget? = null,
)

internal data class ExplorerStartState(
    val remoteName: String,
    val remoteDisplayName: String,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val startAtRoot: Boolean = false,
    val restored: ExplorerRestoredState? = null,
    val loadDirectory: Boolean = true,
    val wrapFileNames: Boolean = true,
    val thumbnailsVisible: Boolean = false,
    val thumbnailSizeLimit: Long = SettingsSnapshot().thumbnailSizeLimit,
)

internal data class ExplorerSnapshot(
    val path: String,
    val items: List<FileItem>,
    val searchMode: Boolean,
    val searchString: String?,
    val renameItem: FileItem?,
    val selectedItems: List<FileItem>,
    val moveMode: Boolean,
    val moveItems: List<FileItem>,
    val startAtRoot: Boolean,
    val downloadList: List<FileItem>,
    val moveStartPath: String?,
    val syncDirection: Int,
    val syncRemotePath: String?,
    val syncTarget: SyncRemoteTarget? = null,
)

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

internal data class ExplorerPreparedDirectory(
    val sorted: List<FileItem>,
    val visible: List<FileItem>,
    val sortOrder: Int,
)

internal data class ExplorerPreparedSort(
    val fullSorted: List<FileItem>,
    val visible: List<FileItem>,
    val sortOrder: Int,
)

internal data class ExplorerFileMenuCapabilities(
    val showProperties: Boolean = true,
    val showOpenAs: Boolean,
    val showDownload: Boolean,
    val showMove: Boolean = true,
    val showRename: Boolean = true,
    val showDelete: Boolean = true,
    val showLink: Boolean,
    val showServe: Boolean = true,
    val showSync: Boolean,
)

internal data class ExplorerFolderMenuCapabilities(
    val sortVisible: Boolean,
    val selectAllVisible: Boolean,
    val goToVisible: Boolean,
    val linkVisible: Boolean,
    val serveVisible: Boolean,
    val syncVisible: Boolean,
    val emptyTrashVisible: Boolean,
)

/** Pure explorer path, breadcrumb, sorting, search and capability rules shared with tests. */
internal object ExplorerLogic {
    fun rootPath(remoteName: String): String = "//$remoteName"

    fun identity(item: FileItem): Pair<String?, String> = item.remote?.name to item.path.trimEnd('/')

    /**
     * Mirrors the legacy explorer path stack loop exactly. A leading slash stops the
     * loop after the root sentinel has been pushed.
     */
    fun buildPathStack(
        remoteName: String,
        path: String,
    ): List<String> {
        val root = rootPath(remoteName)
        if (root == path) return emptyList()
        val stack = mutableListOf(root)
        var index = 0
        while (true) {
            val next = path.indexOf('/', index)
            index = next
            if (next <= 0) break
            stack.add(path.substring(0, next))
            index++
        }
        return stack
    }

    /** Mirrors BreadcrumbView.buildBreadCrumbsFromPath without touching views. */
    fun crumbsFromPath(path: String): List<ExplorerBreadcrumb> {
        val crumbs = mutableListOf<ExplorerBreadcrumb>()
        var index = 0
        while (true) {
            val next = path.indexOf('/', index)
            index = next
            if (next <= 0) break
            val fullPath = path.substring(0, next)
            val slash = fullPath.lastIndexOf('/')
            val title = if (slash > 0) fullPath.substring(slash + 1) else fullPath
            crumbs.add(ExplorerBreadcrumb(title, fullPath))
            index++
        }
        val lastSlash = path.lastIndexOf('/')
        if (lastSlash > 0) {
            crumbs.add(ExplorerBreadcrumb(path.substring(lastSlash + 1), path))
        } else {
            crumbs.add(ExplorerBreadcrumb(path, path))
        }
        return crumbs
    }

    fun initialBreadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        path: String,
    ): List<ExplorerBreadcrumb> {
        val root = rootPath(remoteName)
        val crumbs = mutableListOf(ExplorerBreadcrumb(remoteDisplayName, root))
        if (path.isNotEmpty() && path != root) {
            crumbs.addAll(crumbsFromPath(path))
        }
        return crumbs
    }

    fun breadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        path: String,
    ): List<ExplorerBreadcrumb> = initialBreadcrumbs(remoteName, remoteDisplayName, path)

    fun removeBreadcrumbsUpTo(
        breadcrumbs: List<ExplorerBreadcrumb>,
        path: String,
    ): List<ExplorerBreadcrumb> {
        val remaining = breadcrumbs.toMutableList()
        while (remaining.isNotEmpty()) {
            if (remaining.last().path == path) break
            remaining.removeAt(remaining.lastIndex)
        }
        return remaining
    }

    fun removeLastBreadcrumb(breadcrumbs: List<ExplorerBreadcrumb>): List<ExplorerBreadcrumb> =
        if (breadcrumbs.isEmpty()) breadcrumbs else breadcrumbs.dropLast(1)

    fun cancelMoveBreadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        moveStartPath: String,
    ): List<ExplorerBreadcrumb> {
        val root = rootPath(remoteName)
        val crumbs = mutableListOf<ExplorerBreadcrumb>()
        if (moveStartPath != root) {
            crumbs.addAll(crumbsFromPath(moveStartPath))
        }
        crumbs.add(ExplorerBreadcrumb(remoteDisplayName, root))
        return crumbs
    }

    fun pathStackAfterBreadcrumb(
        stack: List<String>,
        target: String,
    ): List<String> {
        val index = stack.indexOfLast { it == target }
        return if (index >= 0) stack.take(index) else emptyList()
    }

    fun newDirectoryPath(
        remoteName: String,
        currentPath: String,
        input: String,
        startAtRoot: Boolean = false,
    ): String? {
        if (input.trim().isEmpty()) return null
        return if (currentPath == rootPath(remoteName)) {
            if (startAtRoot) "/$input" else input
        } else {
            "$currentPath/$input"
        }
    }

    fun renameTargetPath(
        remoteName: String,
        currentPath: String,
        input: String,
        startAtRoot: Boolean = false,
    ): String =
        if (currentPath == rootPath(remoteName)) {
            if (startAtRoot) "/$input" else input
        } else {
            "$currentPath/$input"
        }

    /**
     * Builds the versioned sync destination for an explorer path. Root mode keeps
     * absolute root semantics, while home mode keeps relative paths relative to
     * the remote's home. Ambiguous canonical paths for another remote fail closed.
     */
    fun syncTarget(
        remoteName: String,
        path: String,
        startAtRoot: Boolean,
    ): SyncRemoteTarget? {
        val root = rootPath(remoteName)
        val relative =
            when {
                remoteName.isBlank() -> null
                path.isEmpty() || path == root -> ""
                path.startsWith("$root/") -> path.removePrefix("$root/").trimEnd('/')
                path.startsWith("//") -> null
                path.startsWith("/") -> path.trim('/')
                else -> path.trimEnd('/')
            } ?: return null
        val rawSegments = relative.split('/').filter { it.isNotEmpty() }
        return if (rawSegments.any { it == "." || it == ".." }) {
            null
        } else {
            SyncRemoteTarget.create(
                remoteName = remoteName,
                rootMode = startAtRoot,
                relativeSegments = rawSegments,
            )
        }
    }

    fun movedItemSourceParentPath(
        item: FileItem,
        remoteName: String,
    ): String {
        val oldPath = item.path
        val index = oldPath.lastIndexOf(item.name)
        return if (index > 0) oldPath.substring(0, index - 1) else rootPath(remoteName)
    }

    fun syncDirectionForOption(optionIndex: Int): Int =
        when (optionIndex + 1) {
            SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> {
                SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
            }

            SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> {
                SyncDirectionObject.COPY_LOCAL_TO_REMOTE
            }

            SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> {
                SyncDirectionObject.COPY_REMOTE_TO_LOCAL
            }

            else -> {
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            }
        }

    fun prepareDirectory(
        items: List<FileItem>,
        sortOrder: Int,
        searchMode: Boolean,
        searchString: String?,
    ): ExplorerPreparedDirectory {
        val mutable = items.toMutableList()
        val updatedToken = DirectoryOrganizer.sortCurrent(mutable, sortOrder)
        val sorted = mutable.toList()
        val visible =
            if (searchMode && searchString != null) {
                ArrayList(DirectoryOrganizer.filter(sorted, searchString))
            } else {
                sorted
            }
        return ExplorerPreparedDirectory(sorted, visible, updatedToken)
    }

    fun filterForSearch(
        items: List<FileItem>,
        query: String,
    ): List<FileItem> = ArrayList(DirectoryOrganizer.filter(items, query))

    /**
     * Mirrors legacy searchDirContent: returns null when the currently displayed
     * subset already matches what should be shown.
     */
    fun nextSearchContent(
        content: List<FileItem>,
        currentShown: List<FileItem>,
        search: String,
    ): List<FileItem>? {
        if (search.isEmpty()) {
            return if (currentShown == content) null else content
        }
        val results = filterForSearch(content, search)
        return if (currentShown == results) null else results
    }

    fun sortFieldForSelection(sortById: Int): SortField =
        when (sortById) {
            R.id.radio_sort_date -> SortField.DATE
            R.id.radio_sort_size -> SortField.SIZE
            else -> SortField.NAME
        }

    fun sortTokenForSelection(
        sortById: Int,
        sortOrderId: Int,
    ): Int {
        val field = sortFieldForSelection(sortById)
        val ascending = sortOrderId == R.id.radio_sort_ascending
        return when (field) {
            SortField.NAME -> if (ascending) SortOrder.ALPHA_ASCENDING else SortOrder.ALPHA_DESCENDING
            SortField.DATE -> if (ascending) SortOrder.MOD_TIME_ASCENDING else SortOrder.MOD_TIME_DESCENDING
            SortField.SIZE -> if (ascending) SortOrder.SIZE_ASCENDING else SortOrder.SIZE_DESCENDING
        }
    }

    fun prepareSortedSelection(
        content: List<FileItem>,
        sortById: Int,
        sortOrderId: Int,
        searchMode: Boolean,
        shownItems: List<FileItem>,
    ): ExplorerPreparedSort {
        val mutable = content.toMutableList()
        val field = sortFieldForSelection(sortById)
        val ascending = sortOrderId == R.id.radio_sort_ascending
        val updatedToken = DirectoryOrganizer.sortBySelection(mutable, field, ascending)
        val sorted = mutable.toList()
        val visible =
            if (searchMode) {
                val shown = shownItems.toHashSet()
                sorted.filter { it in shown }
            } else {
                sorted
            }
        return ExplorerPreparedSort(sorted, visible, updatedToken)
    }

    fun fileMenuCapabilities(
        item: FileItem,
        remote: RemoteItem,
    ): ExplorerFileMenuCapabilities =
        ExplorerFileMenuCapabilities(
            showOpenAs = !item.isDir,
            showDownload =
                !(remote.isRemoteType(RemoteItem.LOCAL, RemoteItem.SAFW) || remote.isPathAlias),
            showLink = remote.hasLinkSupport(),
            showSync = item.isDir && remote.hasSyncSupport(),
        )

    fun folderMenuCapabilities(
        remote: RemoteItem,
        mode: ExplorerChromeMode,
    ): ExplorerFolderMenuCapabilities {
        val normal = mode == ExplorerChromeMode.NORMAL
        return ExplorerFolderMenuCapabilities(
            sortVisible = true,
            selectAllVisible = mode != ExplorerChromeMode.MOVE,
            goToVisible = normal && remote.isRemoteType(RemoteItem.SFTP),
            linkVisible = normal && !remote.isCrypt && remote.hasLinkSupport(),
            serveVisible = normal,
            syncVisible = remote.hasSyncSupport(),
            emptyTrashVisible = normal && remote.hasTrashCan(),
        )
    }
}

internal object ExplorerSavedState {
    const val SAVED_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    const val SAVED_CONTENT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    const val SAVED_SEARCH_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    const val SAVED_SEARCH_STRING = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    const val SAVED_RENAME_ITEM = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_RENAME_ITEM"
    const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    const val SAVED_IS_IN_MOVE_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_IS_IN_MOVE_MODE"
    const val SAVED_START_AT_BOOT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"
    const val SAVED_DOWNLOAD_LIST = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_DOWNLOAD_LIST"
    const val SAVED_MOVE_START_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_MOVE_START_PATH"
    const val SAVED_SYNC_DIRECTION = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_DIRECTION"
    const val SAVED_SYNC_REMOTE_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_REMOTE_PATH"
    const val SAVED_SYNC_TARGET_VERSION = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_TARGET_VERSION"
    const val SAVED_SYNC_TARGET_REMOTE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_TARGET_REMOTE"
    const val SAVED_SYNC_TARGET_ROOT_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_TARGET_ROOT_MODE"
    const val SAVED_SYNC_TARGET_SEGMENTS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_TARGET_SEGMENTS"
    private const val MAX_SAVED_CONTENT_BYTES = 250 * 1024

    fun write(
        outState: Bundle,
        snapshot: ExplorerSnapshot,
    ) {
        outState.putString(SAVED_PATH, snapshot.path)
        outState.putParcelableArrayList(SAVED_CONTENT, ArrayList(snapshot.items))
        outState.putBoolean(SAVED_SEARCH_MODE, snapshot.searchMode)
        outState.putParcelable(SAVED_RENAME_ITEM, snapshot.renameItem)
        outState.putBoolean(SAVED_START_AT_BOOT, snapshot.startAtRoot)
        outState.putInt(SAVED_SYNC_DIRECTION, snapshot.syncDirection)
        if (snapshot.searchMode) {
            outState.putString(SAVED_SEARCH_STRING, snapshot.searchString)
        }
        if (snapshot.selectedItems.isNotEmpty()) {
            outState.putParcelableArrayList(
                SAVED_SELECTED_ITEMS,
                ArrayList(snapshot.selectedItems),
            )
        }
        if (snapshot.moveMode) {
            outState.putBoolean(SAVED_IS_IN_MOVE_MODE, true)
            outState.putParcelableArrayList(
                SAVED_SELECTED_ITEMS,
                ArrayList(snapshot.moveItems),
            )
        }
        if (snapshot.downloadList.isNotEmpty()) {
            outState.putParcelableArrayList(
                SAVED_DOWNLOAD_LIST,
                ArrayList(snapshot.downloadList),
            )
        }
        if (snapshot.moveStartPath != null) {
            outState.putString(SAVED_MOVE_START_PATH, snapshot.moveStartPath)
        }
        if (snapshot.syncRemotePath != null) {
            outState.putString(SAVED_SYNC_REMOTE_PATH, snapshot.syncRemotePath)
        }
        snapshot.syncTarget?.takeIf { it.isValid() }?.let { target ->
            outState.putInt(SAVED_SYNC_TARGET_VERSION, target.version)
            outState.putString(SAVED_SYNC_TARGET_REMOTE, target.remoteName)
            outState.putBoolean(SAVED_SYNC_TARGET_ROOT_MODE, target.rootMode)
            outState.putStringArrayList(
                SAVED_SYNC_TARGET_SEGMENTS,
                ArrayList(target.relativeSegments),
            )
        }
        if (LargeParcel.calculateBundleSize(outState) > MAX_SAVED_CONTENT_BYTES) {
            outState.remove(SAVED_CONTENT)
        }
    }

    @Suppress("DEPRECATION", "ReturnCount")
    fun read(outState: Bundle?): ExplorerRestoredState? {
        if (outState == null) return null
        val path = outState.getString(SAVED_PATH) ?: return null
        val items =
            if (outState.containsKey(SAVED_CONTENT)) {
                outState.getParcelableArrayList<FileItem>(SAVED_CONTENT) ?: emptyList()
            } else {
                null
            }
        return ExplorerRestoredState(
            path = path,
            items = items,
            searchMode = outState.getBoolean(SAVED_SEARCH_MODE, false),
            searchString = outState.getString(SAVED_SEARCH_STRING),
            renameItem = outState.getParcelable(SAVED_RENAME_ITEM),
            selectedItems =
                outState.getParcelableArrayList<FileItem>(SAVED_SELECTED_ITEMS).orEmpty(),
            moveMode = outState.getBoolean(SAVED_IS_IN_MOVE_MODE, false),
            startAtRoot = outState.getBoolean(SAVED_START_AT_BOOT, false),
            downloadList =
                outState.getParcelableArrayList<FileItem>(SAVED_DOWNLOAD_LIST).orEmpty(),
            moveStartPath = outState.getString(SAVED_MOVE_START_PATH),
            syncDirection =
                if (outState.containsKey(SAVED_SYNC_DIRECTION)) {
                    outState.getInt(SAVED_SYNC_DIRECTION)
                } else {
                    -1
                },
            syncRemotePath = outState.getString(SAVED_SYNC_REMOTE_PATH),
            syncTarget =
                if (
                    outState.containsKey(SAVED_SYNC_TARGET_VERSION) &&
                    outState.containsKey(SAVED_SYNC_TARGET_REMOTE)
                ) {
                    SyncRemoteTarget(
                        version = outState.getInt(SAVED_SYNC_TARGET_VERSION, -1),
                        remoteName = outState.getString(SAVED_SYNC_TARGET_REMOTE).orEmpty(),
                        rootMode = outState.getBoolean(SAVED_SYNC_TARGET_ROOT_MODE, false),
                        relativeSegments =
                            outState.getStringArrayList(SAVED_SYNC_TARGET_SEGMENTS).orEmpty(),
                    ).takeIf { it.isValid() }
                } else {
                    null
                },
        )
    }

    fun removeContent(outState: Bundle) {
        outState.remove(SAVED_CONTENT)
    }
}

internal data class ExplorerThumbnailParams(
    val auth: String,
    val port: Int,
) {
    companion object {
        const val DEFAULT_PORT = 29179

        fun create(
            allocatePort: (Int, Boolean) -> Int,
            randomBytes: (ByteArray) -> Unit = { bytes -> SecureRandom().nextBytes(bytes) },
        ): ExplorerThumbnailParams {
            val values = ByteArray(16)
            randomBytes(values)
            val auth =
                Base64.encodeToString(
                    values,
                    Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE,
                )
            return ExplorerThumbnailParams(
                auth = auth,
                port = allocatePort(DEFAULT_PORT, true),
            )
        }
    }
}
