package ca.pkay.rcloneexplorer.benchmark

import java.io.File
import java.util.UUID

/**
 * Ownership-checked fixture filesystem operations shared by the macrobenchmarks and their
 * behavior tests. Cleanup never recursively removes a directory: it verifies the marker
 * written by this harness, removes only the known fixture files and marker, and requires the
 * directory to be empty before removing it.
 */
internal object BenchmarkFixtureStorage {
    const val DIRECTORY_PREFIX = "0-roundsync-scroll-fixture-"
    const val MARKER_FILE_NAME = ".roundsync-benchmark-fixture"
    private const val MARKER_PREFIX = "roundsync-benchmark-scroll-fixture:"
    private val TOKEN_PATTERN = Regex("[A-Za-z0-9._-]+")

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

    fun createOwnedFixture(
        parentDirectory: File,
        directoryName: String,
        fileNames: List<String>,
    ): File {
        requireOwnedDirectoryName(directoryName)
        requireValidFileNames(fileNames)
        require(parentDirectory.isDirectory) { "Fixture parent does not exist: $parentDirectory" }
        val target = File(parentDirectory, directoryName)
        check(!target.exists()) {
            "Refusing to touch existing path without ownership verification: $target"
        }
        check(target.mkdir()) { "Unable to create fixture directory: $target" }
        try {
            File(target, MARKER_FILE_NAME).writeText(markerContent(directoryName), Charsets.UTF_8)
            fileNames.forEach { name ->
                File(target, name).writeText("", Charsets.UTF_8)
            }
            return target
        } catch (e: Exception) {
            // Only remove entries this call may have created, then the directory if now empty.
            fileNames.forEach { name -> File(target, name).delete() }
            File(target, MARKER_FILE_NAME).delete()
            target.delete()
            throw e
        }
    }

    fun removeOwnedFixture(
        parentDirectory: File,
        directoryName: String,
        fileNames: List<String>,
    ): Boolean {
        requireOwnedDirectoryName(directoryName)
        requireValidFileNames(fileNames)
        val target = File(parentDirectory, directoryName)
        if (!target.exists()) return false
        check(target.isDirectory) {
            "Refusing to clean fixture path that is not an owned directory: $target"
        }
        val markerFile = File(target, MARKER_FILE_NAME)
        check(markerFile.isFile) {
            "Refusing to clean directory without an ownership marker: $target"
        }
        check(isOwnedMarker(directoryName, markerFile.readText(Charsets.UTF_8))) {
            "Refusing to clean directory with a mismatched ownership marker: $target"
        }
        val expectedEntries = (fileNames + MARKER_FILE_NAME).toSet()
        val entries =
            target.list()?.toSet()
                ?: error("Unable to list fixture directory: $target")
        val unexpectedEntries = entries - expectedEntries
        check(unexpectedEntries.isEmpty()) {
            "Refusing to clean directory containing unexpected entries " +
                "$unexpectedEntries: $target"
        }
        fileNames.forEach { name ->
            val file = File(target, name)
            if (file.exists()) {
                check(file.isFile && file.delete()) {
                    "Unable to remove fixture file: $file"
                }
            }
        }
        check(markerFile.delete()) { "Unable to remove fixture marker: $markerFile" }
        check(target.delete()) { "Unable to remove fixture directory: $target" }
        return true
    }

    private fun requireOwnedDirectoryName(directoryName: String) {
        require(directoryName.startsWith(DIRECTORY_PREFIX)) {
            "Fixture directory name must start with $DIRECTORY_PREFIX: $directoryName"
        }
        val token = directoryName.removePrefix(DIRECTORY_PREFIX)
        require(token.isNotEmpty() && TOKEN_PATTERN.matches(token)) {
            "Invalid fixture directory name: $directoryName"
        }
    }

    private fun requireValidFileNames(fileNames: List<String>) {
        require(fileNames.isNotEmpty()) { "Fixture file list must not be empty" }
        require(fileNames.distinct().size == fileNames.size) {
            "Fixture file names must be unique"
        }
        fileNames.forEach { name ->
            require(name.isNotEmpty() && '/' !in name && name != MARKER_FILE_NAME) {
                "Invalid fixture file name: $name"
            }
        }
    }
}
