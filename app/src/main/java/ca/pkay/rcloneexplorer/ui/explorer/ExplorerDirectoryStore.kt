package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem

/** Owns the directory cache and its content revision counter. */
internal class ExplorerDirectoryStore(
    now: () -> Long,
) {
    private val directory = DirectoryObject(now)

    var revision: Long = 0L
        private set

    val content: MutableList<FileItem>
        get() = directory.directoryContent

    val contentCopy: List<FileItem>
        get() = directory.directoryContent.toList()

    fun clear() {
        directory.clear()
        revision++
    }

    fun clearAndSetPath(path: String?) {
        directory.clear()
        directory.setPath(path)
        revision++
    }

    fun setPath(path: String?) {
        directory.setPath(path)
        revision++
    }

    fun set(
        path: String?,
        items: List<FileItem>,
    ) {
        directory.set(path, items)
        revision++
    }

    fun setContent(
        items: List<FileItem>,
        refreshTimestamp: Boolean = true,
    ) {
        directory.setContent(items, refreshTimestamp)
        revision++
    }

    fun restoreFromCache(path: String?) {
        directory.restoreFromCache(path)
        revision++
    }

    fun isPathInCache(path: String?): Boolean = directory.isPathInCache(path)

    fun isContentValid(path: String?): Boolean = directory.isContentValid(path)

    fun removePathFromCache(path: String?) {
        directory.removePathFromCache(path)
    }
}
