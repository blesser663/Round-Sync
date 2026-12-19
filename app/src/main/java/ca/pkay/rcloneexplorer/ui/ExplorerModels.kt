package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem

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
