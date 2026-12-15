package ca.pkay.rcloneexplorer.ui

internal data class LogEntryUi(
    val title: String,
    val details: String,
    val timestamp: Long,
    val type: Int,
)
