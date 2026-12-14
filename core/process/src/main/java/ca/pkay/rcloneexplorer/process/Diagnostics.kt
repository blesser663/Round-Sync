package ca.pkay.rcloneexplorer.process

/** Drop the entire record when a value may span whitespace, lines or nested JSON. */
object Diagnostics {
    private val sensitive = Regex(
        """(?i)authorization|cookie|proxy|password|passwd|--(?:rc-)?pass|token|secret|api[_-]?key|bearer |://|[\\/]|[{}]|rclone\.conf"""
    )

    fun sanitize(message: String): String =
        if (sensitive.containsMatchIn(message)) "[redacted]" else message.take(1024)
}
