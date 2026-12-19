package ca.pkay.rcloneexplorer.config

internal data class LocalAliasDescriptor(
    val id: String,
    val name: String,
    val path: String,
) {
    val createOptions: List<String> get() = listOf(id, "alias", "remote", path)
    val updateOptions: List<String> get() = listOf(id, "remote", path)
}
