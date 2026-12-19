package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb

/** Pure explorer path, path-stack and breadcrumb formatting rules. */
@Suppress("TooManyFunctions")
internal object ExplorerPathHistory {
    fun rootPath(remoteName: String): String = "//$remoteName"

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

    fun movedItemSourceParentPath(
        item: FileItem,
        remoteName: String,
    ): String {
        val oldPath = item.path
        val index = oldPath.lastIndexOf(item.name)
        return if (index > 0) oldPath.substring(0, index - 1) else rootPath(remoteName)
    }
}

/** Per-path scroll positions kept for the lifetime of the explorer ViewModel. */
internal class ExplorerScrollPositions {
    private val positions = mutableMapOf<String, Int>()

    fun record(
        path: String,
        position: Int,
    ) {
        positions[path] = position
    }

    fun positionFor(path: String): Int? = positions[path]
}
