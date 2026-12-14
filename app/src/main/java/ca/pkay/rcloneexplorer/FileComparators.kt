package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import java.io.File
import java.util.Locale

class FileComparators {
    class SortAlphaAscending : Comparator<FileItem> by remoteOrder(remoteName)
    class SortAlphaDescending : Comparator<FileItem> by remoteOrder(remoteName.descending())
    class SortSizeAscending : Comparator<FileItem> by remoteOrder(remoteSize, directoryName)
    class SortSizeDescending : Comparator<FileItem> by remoteOrder(remoteSize.descending(), directoryName)
    class SortModTimeAscending : Comparator<FileItem> by remoteOrder(remoteTime)
    class SortModTimeDescending : Comparator<FileItem> by remoteOrder(remoteTime.descending())

    class SortFileAlphaAscending : Comparator<File> by localOrder(localName)
    class SortFileAlphaDescending : Comparator<File> by localOrder(localName.descending())
    class SortFileSizeAscending : Comparator<File> by localOrder(localSize, localName)
    class SortFileSizeDescending : Comparator<File> by localOrder(localSize.descending(), localName)
    class SortFileModTimeAscending : Comparator<File> by localOrder(localTime)
    class SortFileModTimeDescending : Comparator<File> by localOrder(localTime.descending())
}

private val remoteName = compareBy<FileItem> { it.name.lowercase(Locale.getDefault()) }
private val remoteSize = compareBy<FileItem> { it.size }
private val remoteTime = compareBy<FileItem> { it.modTime }
// Size sorts historically use case-sensitive names for remote directories only.
private val directoryName = compareBy<FileItem> { it.name }

private val localName = compareBy<File> { it.name.lowercase(Locale.getDefault()) }
private val localSize = compareBy<File> { it.length() }
private val localTime = compareBy<File> { it.lastModified() }

private fun remoteOrder(files: Comparator<FileItem>, directories: Comparator<FileItem> = files) =
    directoriesFirst(files, directories) { it.isDir }

private fun localOrder(files: Comparator<File>, directories: Comparator<File> = files) =
    directoriesFirst(files, directories) { it.isDirectory }

private inline fun <T> directoriesFirst(
    files: Comparator<T>,
    directories: Comparator<T>,
    crossinline isDirectory: (T) -> Boolean
): Comparator<T> = Comparator { left, right ->
    val leftDir = isDirectory(left)
    val rightDir = isDirectory(right)
    when {
        leftDir != rightDir -> if (leftDir) -1 else 1
        leftDir -> directories.compare(left, right)
        else -> files.compare(left, right)
    }
}

private fun <T> Comparator<T>.descending(): Comparator<T> =
    Comparator { left, right -> compare(right, left) }
