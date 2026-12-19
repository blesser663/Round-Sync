package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.util.LargeParcel
import java.util.ArrayList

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
