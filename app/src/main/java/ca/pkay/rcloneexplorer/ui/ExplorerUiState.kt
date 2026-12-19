package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Immutable
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import java.util.Objects

/** Immutable state rendered by the Compose explorer and reflected by ExplorerChrome. */
@Immutable
@Suppress("LongParameterList")
internal class ExplorerUiState(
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
    private var cachedItemsContentHash: Int? = null
    private var cachedSelectedItemsLookup: Set<FileItem>? = null
    private var cachedStateHash: Int? = null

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

    internal val itemContentHash: Int
        get() =
            cachedItemsContentHash ?: ExplorerStateEquality.itemContentHash(items).also {
                cachedItemsContentHash = it
            }

    internal fun isItemSelected(item: FileItem): Boolean = selectedItemsLookup().contains(item)

    private fun selectedItemsLookup(): Set<FileItem> =
        cachedSelectedItemsLookup ?: run {
            val lookup = if (selectedItems.isEmpty()) emptySet() else selectedItems.toHashSet()
            cachedSelectedItemsLookup = lookup
            lookup
        }

    @Suppress("LongParameterList")
    fun copy(
        remoteName: String = this.remoteName,
        remoteDisplayName: String = this.remoteDisplayName,
        currentPath: String = this.currentPath,
        pathStack: List<String> = this.pathStack,
        breadcrumbs: List<ExplorerBreadcrumb> = this.breadcrumbs,
        items: List<FileItem> = this.items,
        initialized: Boolean = this.initialized,
        loading: Boolean = this.loading,
        directoryError: ExplorerDirectoryError? = this.directoryError,
        sortOrder: Int = this.sortOrder,
        searchMode: Boolean = this.searchMode,
        searchString: String? = this.searchString,
        selectedItems: List<FileItem> = this.selectedItems,
        moveMode: Boolean = this.moveMode,
        moveItems: List<FileItem> = this.moveItems,
        moveStartPath: String? = this.moveStartPath,
        renameItem: FileItem? = this.renameItem,
        downloadList: List<FileItem> = this.downloadList,
        syncRemotePath: String? = this.syncRemotePath,
        syncTarget: SyncRemoteTarget? = this.syncTarget,
        syncDirection: Int = this.syncDirection,
        startAtRoot: Boolean = this.startAtRoot,
        wrapFileNames: Boolean = this.wrapFileNames,
        thumbnailsVisible: Boolean = this.thumbnailsVisible,
        thumbnailSizeLimit: Long = this.thumbnailSizeLimit,
        scrollPosition: Int? = this.scrollPosition,
        scrollOffset: Int = this.scrollOffset,
        scrollToken: Int = this.scrollToken,
    ): ExplorerUiState {
        val copied =
            ExplorerUiState(
                remoteName = remoteName,
                remoteDisplayName = remoteDisplayName,
                currentPath = currentPath,
                pathStack = pathStack,
                breadcrumbs = breadcrumbs,
                items = items,
                initialized = initialized,
                loading = loading,
                directoryError = directoryError,
                sortOrder = sortOrder,
                searchMode = searchMode,
                searchString = searchString,
                selectedItems = selectedItems,
                moveMode = moveMode,
                moveItems = moveItems,
                moveStartPath = moveStartPath,
                renameItem = renameItem,
                downloadList = downloadList,
                syncRemotePath = syncRemotePath,
                syncTarget = syncTarget,
                syncDirection = syncDirection,
                startAtRoot = startAtRoot,
                wrapFileNames = wrapFileNames,
                thumbnailsVisible = thumbnailsVisible,
                thumbnailSizeLimit = thumbnailSizeLimit,
                scrollPosition = scrollPosition,
                scrollOffset = scrollOffset,
                scrollToken = scrollToken,
            )
        if (items === this.items && cachedItemsContentHash != null) {
            copied.cachedItemsContentHash = cachedItemsContentHash
        }
        if (selectedItems === this.selectedItems && cachedSelectedItemsLookup != null) {
            copied.cachedSelectedItemsLookup = cachedSelectedItemsLookup
        }
        return copied
    }

    /**
     * FileItem equality only covers identity (remote, path, name), while the
     * explorer rows render metadata such as size, mod time and MIME type. Keep
     * state emissions distinct when a listing refreshes that metadata.
     */
    override fun equals(other: Any?): Boolean = ExplorerStateEquality.equals(this, other)

    override fun hashCode(): Int =
        cachedStateHash ?: ExplorerStateEquality.hashCodeOf(this).also {
            cachedStateHash = it
        }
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
            state.itemContentHash,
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
                    left.indices.all { index -> sameFileContent(left[index], right[index]) }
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
                    sameModTime(left, right) &&
                    left.size == right.size &&
                    left.mimeType == right.mimeType &&
                    left.isDir == right.isDir
            )

    private fun sameModTime(
        left: FileItem,
        right: FileItem,
    ): Boolean {
        val leftRaw = left.rawModTime
        val rightRaw = right.rawModTime
        if (leftRaw != null && rightRaw != null && leftRaw == rightRaw) return true
        return left.modTime == right.modTime
    }

    private fun itemIdentityHash(item: FileItem?): Int {
        if (item == null) return 0
        var result = 1
        result = 31 * result + (item.remote?.name?.hashCode() ?: 0)
        result = 31 * result + item.remote?.type.hashCode()
        result = 31 * result + item.path.hashCode()
        result = 31 * result + item.name.hashCode()
        return result
    }

    private fun itemIdentityListHash(items: List<FileItem>): Int {
        var result = 1
        for (item in items) {
            result = 31 * result + itemIdentityHash(item)
        }
        return result
    }

    fun itemContentHash(items: List<FileItem>): Int {
        var result = 1
        for (item in items) {
            var itemHash = 1
            itemHash = 31 * itemHash + item.name.hashCode()
            itemHash = 31 * itemHash + item.path.hashCode()
            itemHash = 31 * itemHash + (item.remote?.name?.hashCode() ?: 0)
            itemHash = 31 * itemHash + item.remote?.type.hashCode()
            itemHash = 31 * itemHash + item.modTime.hashCode()
            itemHash = 31 * itemHash + item.size.hashCode()
            itemHash = 31 * itemHash + item.mimeType.hashCode()
            itemHash = 31 * itemHash + item.isDir.hashCode()
            result = 31 * result + itemHash
        }
        return result
    }
}
