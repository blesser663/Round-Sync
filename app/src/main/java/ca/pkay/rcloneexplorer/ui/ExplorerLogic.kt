package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.ui.explorer.ExplorerPathHistory
import java.util.ArrayList
import java.util.Locale

/** Pure explorer path, breadcrumb, sorting, search and capability rules shared with tests. */
@Suppress("TooManyFunctions")
internal object ExplorerLogic {
    fun rootPath(remoteName: String): String = ExplorerPathHistory.rootPath(remoteName)

    fun identity(item: FileItem): Pair<String?, String> = item.remote?.name to item.path.trimEnd('/')

    fun buildPathStack(
        remoteName: String,
        path: String,
    ): List<String> = ExplorerPathHistory.buildPathStack(remoteName, path)

    fun crumbsFromPath(path: String): List<ExplorerBreadcrumb> = ExplorerPathHistory.crumbsFromPath(path)

    fun initialBreadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        path: String,
    ): List<ExplorerBreadcrumb> = ExplorerPathHistory.initialBreadcrumbs(remoteName, remoteDisplayName, path)

    fun breadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        path: String,
    ): List<ExplorerBreadcrumb> = ExplorerPathHistory.breadcrumbs(remoteName, remoteDisplayName, path)

    fun removeBreadcrumbsUpTo(
        breadcrumbs: List<ExplorerBreadcrumb>,
        path: String,
    ): List<ExplorerBreadcrumb> = ExplorerPathHistory.removeBreadcrumbsUpTo(breadcrumbs, path)

    fun removeLastBreadcrumb(breadcrumbs: List<ExplorerBreadcrumb>): List<ExplorerBreadcrumb> =
        ExplorerPathHistory.removeLastBreadcrumb(breadcrumbs)

    fun cancelMoveBreadcrumbs(
        remoteName: String,
        remoteDisplayName: String,
        moveStartPath: String,
    ): List<ExplorerBreadcrumb> =
        ExplorerPathHistory.cancelMoveBreadcrumbs(remoteName, remoteDisplayName, moveStartPath)

    fun pathStackAfterBreadcrumb(
        stack: List<String>,
        target: String,
    ): List<String> = ExplorerPathHistory.pathStackAfterBreadcrumb(stack, target)

    fun newDirectoryPath(
        remoteName: String,
        currentPath: String,
        input: String,
        startAtRoot: Boolean = false,
    ): String? = ExplorerPathHistory.newDirectoryPath(remoteName, currentPath, input, startAtRoot)

    fun renameTargetPath(
        remoteName: String,
        currentPath: String,
        input: String,
        startAtRoot: Boolean = false,
    ): String = ExplorerPathHistory.renameTargetPath(remoteName, currentPath, input, startAtRoot)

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
    ): String = ExplorerPathHistory.movedItemSourceParentPath(item, remoteName)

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
        cancellationCheck: () -> Unit = {},
    ): ExplorerPreparedDirectory {
        val mutable = items.toMutableList()
        val updatedToken = DirectoryOrganizer.sortCurrent(mutable, sortOrder)
        val sorted = mutable.toList()
        val visible =
            if (searchMode && searchString != null) {
                filterForSearch(sorted, searchString, cancellationCheck = cancellationCheck)
            } else {
                sorted
            }
        return ExplorerPreparedDirectory(sorted, visible, updatedToken)
    }

    fun filterForSearch(
        items: List<FileItem>,
        query: String,
        searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null,
        cancellationCheck: () -> Unit = {},
    ): List<FileItem> {
        if (query.isEmpty()) return ArrayList(items)
        return if (searchIndex != null &&
            searchIndex.items === items &&
            searchIndex.locale == Locale.getDefault()
        ) {
            searchIndex.filter(query, cancellationCheck)
        } else {
            DirectoryOrganizer.filter(items, query, cancellationCheck)
        }
    }

    /**
     * Mirrors legacy searchDirContent: returns null when the currently displayed
     * subset already matches what should be shown.
     */
    fun nextSearchContent(
        content: List<FileItem>,
        currentShown: List<FileItem>,
        search: String,
        searchIndex: DirectoryOrganizer.SearchKeyIndex<FileItem>? = null,
        cancellationCheck: () -> Unit = {},
    ): List<FileItem>? {
        if (search.isEmpty()) {
            return if (currentShown == content) null else content
        }
        val results = filterForSearch(content, search, searchIndex, cancellationCheck)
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
