package ca.pkay.rcloneexplorer.rcd

/** Converts provider document paths into rclone rc parameter syntax. */
internal object RcdPathFormatter {
    fun remoteNameAsFs(remoteName: String): String = "$remoteName:"

    fun pathAsPath(
        remoteName: String,
        path: String,
    ): String = if (path == "//$remoteName") path.substring(remoteName.length + 2) else path
}
