package ca.pkay.rcloneexplorer.rclone

/**
 * Minimal rclone config parser for plain local path aliases. Refuses malformed,
 * duplicate or non-alias sections so the listing falls back to rclone.
 */
internal object AliasConfigParser {
    fun resolveAliasTarget(
        configText: String,
        remoteName: String,
    ): String? {
        val state = AliasParseState()
        configText.lineSequence().forEach { rawLine ->
            parseLine(rawLine.trim(), remoteName, state)
        }
        return if (!state.malformed && state.foundSection && state.type == "alias") state.remote else null
    }

    private fun parseLine(
        line: String,
        remoteName: String,
        state: AliasParseState,
    ) {
        when {
            line.isEmpty() || line.startsWith("#") || line.startsWith(";") -> Unit
            isSectionHeader(line) -> applySectionHeader(line, remoteName, state)
            state.inTarget -> applyTargetLine(line, state)
        }
    }

    private fun isSectionHeader(line: String): Boolean = line.startsWith("[") && line.endsWith("]")

    private fun applySectionHeader(
        line: String,
        remoteName: String,
        state: AliasParseState,
    ) {
        val section = line.substring(1, line.length - 1)
        if (section != remoteName) {
            state.inTarget = false
        } else {
            if (state.foundSection) state.malformed = true
            state.foundSection = true
            state.inTarget = true
        }
    }

    private fun applyTargetLine(
        line: String,
        state: AliasParseState,
    ) {
        val separator = line.indexOf('=')
        if (separator <= 0) {
            state.malformed = true
            return
        }
        val key = line.substring(0, separator).trim()
        val value = line.substring(separator + 1).trim()
        when (key) {
            "type" -> {
                if (state.type == null) {
                    state.type = value
                } else {
                    state.malformed = true
                }
            }

            "remote" -> {
                if (state.remote == null) {
                    state.remote = value
                } else {
                    state.malformed = true
                }
            }
        }
    }
}

private class AliasParseState {
    var foundSection = false
    var inTarget = false
    var malformed = false
    var type: String? = null
    var remote: String? = null
}
