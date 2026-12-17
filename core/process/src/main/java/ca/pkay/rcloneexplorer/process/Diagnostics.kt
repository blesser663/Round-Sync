package ca.pkay.rcloneexplorer.process

/**
 * Diagnostic redaction helper.
 *
 * Sanitization is intentionally aggressive: when a message contains any sensitive marker,
 * the entire record is replaced with "[redacted]" because values may span whitespace, lines
 * or nested JSON. Callers that surface diagnostics to users can treat "[redacted]" as absent
 * and fall back to a generic failure message.
 */
object Diagnostics {
    private val sensitive =
        Regex(
            """(?i)authorization|cookie|proxy|password|passwd|--(?:rc-)?pass|token|secret|api[_-]?key|bearer |://|[\\/]|[{}]|rclone\.conf""",
        )

    fun sanitize(message: String): String = if (sensitive.containsMatchIn(message)) "[redacted]" else message.take(1024)
}
