package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import java.util.Collections

/** Owns the directory cache and its content revision counter. */
internal class ExplorerDirectoryStore(
    now: () -> Long,
) {
    private val directory = DirectoryObject(now)
    private var contentSnapshot: List<FileItem>? = null

    var revision: Long = 0L
        private set

    val content: MutableList<FileItem>
        get() = directory.directoryContent

    /**
     * Immutable view of the current directory content for one [revision].
     * Repeated reads share the snapshot so search-key indexes keyed by list
     * identity stay reusable across queries and callers avoid copying a large
     * listing on the main thread for every keystroke.
     */
    val contentCopy: List<FileItem>
        get() =
            contentSnapshot
                ?: Collections
                    .unmodifiableList(directory.directoryContent.toList())
                    .also { contentSnapshot = it }

    fun clear() {
        directory.clear()
        contentSnapshot = null
        revision++
    }

    fun clearAndSetPath(path: String?) {
        directory.clear()
        directory.setPath(path)
        contentSnapshot = null
        revision++
    }

    fun setPath(path: String?) {
        directory.setPath(path)
        contentSnapshot = null
        revision++
    }

    fun set(
        path: String?,
        items: List<FileItem>,
    ) {
        directory.set(path, items)
        contentSnapshot = null
        revision++
    }

    fun setContent(
        items: List<FileItem>,
        refreshTimestamp: Boolean = true,
    ) {
        directory.setContent(items, refreshTimestamp)
        contentSnapshot = null
        revision++
    }

    fun restoreFromCache(path: String?) {
        directory.restoreFromCache(path)
        contentSnapshot = null
        revision++
    }

    fun isPathInCache(path: String?): Boolean = directory.isPathInCache(path)

    fun isContentValid(path: String?): Boolean = directory.isContentValid(path)

    fun removePathFromCache(path: String?) {
        directory.removePathFromCache(path)
    }
}
