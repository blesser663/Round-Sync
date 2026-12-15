package ca.pkay.rcloneexplorer.ui

internal enum class StorageMetricsKind {
    FAILED,
    USED_ONLY,
    FULL_STATS,
}

internal data class RemotePropertiesUiState(
    val remoteName: String,
    val showAuthorization: Boolean,
    val storageText: String? = null,
)

internal fun storageMetricsKind(
    used: Long,
    total: Long,
    free: Long,
): StorageMetricsKind =
    when {
        used < 0 -> StorageMetricsKind.FAILED
        total < 0 || free < 0 -> StorageMetricsKind.USED_ONLY
        else -> StorageMetricsKind.FULL_STATS
    }
