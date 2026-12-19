package ca.pkay.rcloneexplorer.shell

/** A single shell-owned breadcrumb entry. */
data class ShellBreadcrumb(
    val title: String,
    val path: String,
)

/** Pure breadcrumb rules mirroring the legacy BreadcrumbView contract. */
object ShellBreadcrumbs {
    fun buildFromPath(path: String): List<ShellBreadcrumb> {
        val crumbs = ArrayList<ShellBreadcrumb>(4)
        var index = 0
        var previousSlash = -1
        while (true) {
            val slash = path.indexOf('/', index)
            if (slash <= 0) break
            val fullPath = path.substring(0, slash)
            val displayPath =
                if (previousSlash > 0) {
                    path.substring(previousSlash + 1, slash)
                } else {
                    fullPath
                }
            crumbs += ShellBreadcrumb(displayPath, fullPath)
            previousSlash = slash
            index = slash + 1
        }
        val lastSeparator = path.lastIndexOf('/')
        if (lastSeparator > 0) {
            crumbs += ShellBreadcrumb(path.substring(lastSeparator + 1), path)
        } else {
            crumbs += ShellBreadcrumb(path, path)
        }
        return crumbs
    }

    fun removeUpTo(
        crumbs: List<ShellBreadcrumb>,
        path: String,
    ): List<ShellBreadcrumb> {
        val matchIndex = crumbs.indexOfLast { it.path == path }
        return when {
            matchIndex < 0 -> emptyList()
            matchIndex == crumbs.lastIndex -> crumbs
            else -> crumbs.subList(0, matchIndex + 1).toList()
        }
    }
}
