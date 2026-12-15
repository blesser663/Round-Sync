package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem

internal enum class HashKind {
    MD5,
    SHA1,
}

internal data class FilePropertiesUiState(
    val item: FileItem,
    val showModifiedTime: Boolean,
    val showSize: Boolean,
    val showHashes: Boolean,
    val md5Hash: String? = null,
    val md5Text: String? = null,
    val sha1Hash: String? = null,
    val sha1Text: String? = null,
    val md5Selectable: Boolean = false,
    val sha1Selectable: Boolean = false,
)

internal fun shouldShowModifiedTime(
    isDir: Boolean,
    directoryModifiedTimeSupported: Boolean,
): Boolean = !isDir || directoryModifiedTimeSupported

internal fun shouldShowSize(isDir: Boolean): Boolean = !isDir

internal fun shouldStoreHash(
    result: String,
    error: String,
    unsupported: String,
): Boolean = result != error && result != unsupported
