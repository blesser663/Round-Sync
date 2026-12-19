package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.SyncLog
import org.json.JSONObject

internal data class LogEntryUi(
    val title: String,
    val details: String,
    val timestamp: Long,
    val type: Int,
)

internal fun logEntryUi(entry: JSONObject): LogEntryUi =
    LogEntryUi(
        title = entry.optString(SyncLog.TITLE),
        details = entry.optString(SyncLog.CONTENT),
        timestamp = entry.optLong(SyncLog.TIMESTAMP, -1L),
        type = entry.optInt(SyncLog.TYPE, -1),
    )

internal fun logIconRes(type: Int): Int =
    when (type) {
        SyncLog.TYPE_ERROR -> R.drawable.ic_twotone_error_24
        SyncLog.TYPE_INFO -> R.drawable.ic_twotone_info_24
        else -> 0
    }

internal fun logStatusLabelRes(type: Int): Int? =
    when (type) {
        SyncLog.TYPE_ERROR -> R.string.wave8_activity_status_error
        SyncLog.TYPE_INFO -> R.string.wave8_activity_status_info
        else -> null
    }

internal fun logExpandLabelRes(expanded: Boolean): Int =
    if (expanded) R.string.wave8_activity_hide_details else R.string.wave8_activity_show_details

internal fun logExpandedStateRes(expanded: Boolean): Int =
    if (expanded) R.string.wave8_activity_expanded else R.string.wave8_activity_collapsed

internal fun logDateLabel(
    timestamp: Long,
    relativeTime: (Long) -> CharSequence,
): String = if (timestamp >= 0) relativeTime(timestamp).toString() else ""

private val LogWhitespaceRegex = Regex("\\s+")

internal const val LOG_PREVIEW_MAX_CHARS = 120

/** First non-blank line of the stored details, collapsed to a compact one-line preview. */
internal fun logEntryPreview(details: String): String =
    details
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.replace(LogWhitespaceRegex, " ")
        .orEmpty()

internal fun logEntryTitle(
    title: String,
    details: String,
): String = title.trim().ifBlank { logEntryPreview(details) }

internal fun logEntryNeedsFullDetails(details: String): Boolean {
    val trimmed = details.trim()
    if (trimmed.isEmpty()) return false
    return trimmed.contains('\n') || trimmed.length > LOG_PREVIEW_MAX_CHARS
}
