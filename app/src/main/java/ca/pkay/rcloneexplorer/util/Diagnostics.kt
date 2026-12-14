package ca.pkay.rcloneexplorer.util

/** Drop the entire record when a value may span whitespace, lines or nested JSON. */
internal object Diagnostics {
    private val sensitive = Regex(
        """(?i)authorization|cookie|proxy|password|passwd|--(?:rc-)?pass|token|secret|api[_-]?key|bearer |://|[\\/]|[{}]|[\r\n]|rclone\.conf"""
    )

    fun sanitize(message: String): String =
        if (sensitive.containsMatchIn(message)) "[redacted]" else message.take(1024)
}
