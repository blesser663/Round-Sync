package ca.pkay.rcloneexplorer.sharing

internal enum class ShareFailure {
    PermissionLost,
    DuplicateNames,
    CopyFailed,
    EnqueueFailed,
    PreflightFailed,
}

internal data class ShareDestinationSummary(
    val remoteName: String,
    val remoteDisplayName: String,
    val path: String,
)

internal data class SharingStatusUiState(
    val destination: ShareDestinationSummary? = null,
    val totalFiles: Int = 0,
    val preparedFiles: Int = 0,
    val currentFileName: String? = null,
    val isPreparing: Boolean = false,
    val isQueuing: Boolean = false,
    val failure: ShareFailure? = null,
    val failedFileName: String? = null,
) {
    val isVisible: Boolean
        get() = isPreparing || isQueuing || failure != null
}

internal data class ShareStagingProgress(
    val totalFiles: Int = 0,
    val preparedFiles: Int = 0,
    val currentFileName: String? = null,
    val active: Boolean = false,
)
