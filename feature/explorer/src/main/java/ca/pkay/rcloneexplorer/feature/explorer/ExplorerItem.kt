package ca.pkay.rcloneexplorer.feature.explorer

/** Minimal directory-entry contract consumed by explorer sorting/filtering. */
interface ExplorerItem {
    val name: String
    val size: Long
    val modTime: Long
    val isDir: Boolean
}
