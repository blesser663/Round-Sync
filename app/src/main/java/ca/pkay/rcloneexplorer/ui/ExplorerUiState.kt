package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import java.util.Objects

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
    override fun equals(other: Any?): Boolean = ExplorerStateEquality.equals(this, other)

    override fun hashCode(): Int = ExplorerStateEquality.hashCodeOf(this)
}

/** Equality/hash rules that compare rendered [FileItem] metadata, not only identity. */
@Suppress("TooManyFunctions")
internal object ExplorerStateEquality {
    fun equals(
        left: ExplorerUiState,
        other: Any?,
    ): Boolean {
        if (left === other) return true
        if (other !is ExplorerUiState) return false
        return sameLocationAndContent(left, other) &&
            sameSearchAndSelection(left, other) &&
            sameTransferAndSync(left, other) &&
            sameDisplaySettings(left, other)
    }

    fun hashCodeOf(state: ExplorerUiState): Int =
        Objects.hash(
            state.remoteName,
            state.remoteDisplayName,
            state.currentPath,
            state.pathStack,
            state.breadcrumbs,
            itemContentHash(state.items),
            state.initialized,
            state.loading,
            state.directoryError,
            state.sortOrder,
            state.searchMode,
            state.searchString,
            itemIdentityListHash(state.selectedItems),
            state.moveMode,
            itemIdentityListHash(state.moveItems),
            state.moveStartPath,
            itemIdentityHash(state.renameItem),
            itemIdentityListHash(state.downloadList),
            state.syncRemotePath,
            state.syncTarget,
            state.syncDirection,
            state.startAtRoot,
            state.wrapFileNames,
            state.thumbnailsVisible,
            state.thumbnailSizeLimit,
            state.scrollPosition,
            state.scrollOffset,
            state.scrollToken,
        )

    private fun sameLocationAndContent(
        left: ExplorerUiState,
        other: ExplorerUiState,
    ): Boolean =
        left.remoteName == other.remoteName &&
            left.remoteDisplayName == other.remoteDisplayName &&
            left.currentPath == other.currentPath &&
            left.pathStack == other.pathStack &&
            left.breadcrumbs == other.breadcrumbs &&
            sameItemContent(left.items, other.items) &&
            left.initialized == other.initialized &&
            left.loading == other.loading &&
            left.directoryError == other.directoryError

    private fun sameSearchAndSelection(
        left: ExplorerUiState,
        other: ExplorerUiState,
    ): Boolean =
        left.sortOrder == other.sortOrder &&
            left.searchMode == other.searchMode &&
            left.searchString == other.searchString &&
            left.selectedItems == other.selectedItems &&
            left.moveMode == other.moveMode &&
            left.moveItems == other.moveItems &&
            left.moveStartPath == other.moveStartPath &&
            left.renameItem == other.renameItem

    private fun sameTransferAndSync(
        left: ExplorerUiState,
        other: ExplorerUiState,
    ): Boolean =
        left.downloadList == other.downloadList &&
            left.syncRemotePath == other.syncRemotePath &&
            left.syncTarget == other.syncTarget &&
            left.syncDirection == other.syncDirection

    private fun sameDisplaySettings(
        left: ExplorerUiState,
        other: ExplorerUiState,
    ): Boolean =
        left.startAtRoot == other.startAtRoot &&
            left.wrapFileNames == other.wrapFileNames &&
            left.thumbnailsVisible == other.thumbnailsVisible &&
            left.thumbnailSizeLimit == other.thumbnailSizeLimit &&
            left.scrollPosition == other.scrollPosition &&
            left.scrollOffset == other.scrollOffset &&
            left.scrollToken == other.scrollToken

    private fun sameItemContent(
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

    private fun sameFileContent(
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

    private fun itemIdentityHash(item: FileItem?): Int =
        item?.let { Objects.hash(it.remote?.name, it.remote?.type, it.path, it.name) } ?: 0

    private fun itemIdentityListHash(items: List<FileItem>): Int {
        var result = 1
        items.forEach { item ->
            result = 31 * result + itemIdentityHash(item)
        }
        return result
    }

    private fun itemContentHash(items: List<FileItem>): Int {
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
