package ca.pkay.rcloneexplorer.benchmark

import java.util.UUID

/**
 * Ownership metadata and path validation for benchmark fixture directories.
 *
 * The ownership marker lives inside the fixture directory but is named so it sorts after all
 * `scroll-NNN.txt` fixture files in the explorer's case-insensitive ascending order. The
 * explorer lists dotfiles, so a marker sorting ahead of the fixture rows would become the first
 * visible row and shift `scroll-000.txt` away from the viewport top.
 */
internal object BenchmarkFixtureStorage {
    const val DIRECTORY_PREFIX = "0-roundsync-scroll-fixture-"
    const val MARKER_FILE_NAME = "zz-roundsync-benchmark-fixture"
    private const val MARKER_PREFIX = "roundsync-benchmark-scroll-fixture:"
    private val TOKEN_PATTERN = Regex("[A-Za-z0-9._-]+")
    private const val CONTROL_CHAR_LIMIT = 0x20
    private const val DELETE_CONTROL_CHAR = 0x7f

    fun newDirectoryName(): String {
        val token = "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
        return directoryName(token)
    }

    fun directoryName(token: String): String {
        require(TOKEN_PATTERN.matches(token)) { "Invalid fixture token: $token" }
        return "$DIRECTORY_PREFIX$token"
    }

    fun markerContent(directoryName: String): String {
        requireOwnedDirectoryName(directoryName)
        return "$MARKER_PREFIX$directoryName"
    }

    fun isOwnedMarker(
        directoryName: String,
        marker: String?,
    ): Boolean = marker != null && marker.trim() == "$MARKER_PREFIX$directoryName"

    fun directoryPath(
        parentDirectory: String,
        directoryName: String,
    ): String {
        requireOwnedDirectoryName(directoryName)
        val normalizedParent = parentDirectory.trimEnd('/')
        require(normalizedParent.isNotEmpty()) { "Fixture parent path must not be empty" }
        return "$normalizedParent/$directoryName"
    }

    fun markerPath(
        parentDirectory: String,
        directoryName: String,
    ): String = "${directoryPath(parentDirectory, directoryName)}/$MARKER_FILE_NAME"

    fun requireOwnedDirectoryName(directoryName: String) {
        require(directoryName.startsWith(DIRECTORY_PREFIX)) {
            "Fixture directory name must start with $DIRECTORY_PREFIX: $directoryName"
        }
        val token = directoryName.removePrefix(DIRECTORY_PREFIX)
        require(token.isNotEmpty() && TOKEN_PATTERN.matches(token)) {
            "Invalid fixture directory name: $directoryName"
        }
    }

    fun requireValidFileNames(fileNames: List<String>) {
        require(fileNames.isNotEmpty()) { "Fixture file list must not be empty" }
        require(fileNames.distinct().size == fileNames.size) {
            "Fixture file names must be unique"
        }
        fileNames.forEach { name ->
            require(
                name.isNotEmpty() &&
                    '/' !in name &&
                    name != "." &&
                    name != ".." &&
                    name != MARKER_FILE_NAME,
            ) {
                "Invalid fixture file name: $name"
            }
            require(
                name.none { character ->
                    character.code < CONTROL_CHAR_LIMIT || character.code == DELETE_CONTROL_CHAR
                },
            ) {
                "Fixture file name must not contain control characters: $name"
            }
        }
    }
}
