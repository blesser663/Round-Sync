package ca.pkay.rcloneexplorer.shell

/** A single shell-owned breadcrumb entry. */
data class ShellBreadcrumb(
    val title: String,
    val path: String,
)

/** Pure breadcrumb rules mirroring the legacy BreadcrumbView contract. */
object ShellBreadcrumbs {
    fun buildFromPath(path: String): List<ShellBreadcrumb> {
        val crumbs = mutableListOf<ShellBreadcrumb>()
        var index = 0
        while (path.indexOf("/", index).also { index = it } > 0) {
            val fullPath = path.substring(0, index)
            val separatorIndex = fullPath.lastIndexOf("/")
            val displayPath =
                if (separatorIndex > 0) {
                    fullPath.substring(separatorIndex + 1)
                } else {
                    fullPath
                }
            crumbs += ShellBreadcrumb(displayPath, fullPath)
            index++
        }
        val lastSeparator = path.lastIndexOf("/")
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
        var current = crumbs
        while (current.isNotEmpty()) {
            if (current.last().path == path) {
                return current
            }
            current = current.dropLast(1)
        }
        return emptyList()
    }
}
