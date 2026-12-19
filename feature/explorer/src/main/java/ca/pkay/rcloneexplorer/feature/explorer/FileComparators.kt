package ca.pkay.rcloneexplorer.feature.explorer

import java.io.File
import java.util.Locale

class FileComparators {
    class SortAlphaAscending : Comparator<ExplorerItem> by remoteOrder(remoteName)

    class SortAlphaDescending : Comparator<ExplorerItem> by remoteOrder(remoteName.descending())

    class SortSizeAscending : Comparator<ExplorerItem> by remoteOrder(remoteSize, directoryName)

    class SortSizeDescending : Comparator<ExplorerItem> by remoteOrder(remoteSize.descending(), directoryName)

    class SortModTimeAscending : Comparator<ExplorerItem> by remoteOrder(remoteTime)

    class SortModTimeDescending : Comparator<ExplorerItem> by remoteOrder(remoteTime.descending())

    class SortFileAlphaAscending : Comparator<File> by localOrder(localName)

    class SortFileAlphaDescending : Comparator<File> by localOrder(localName.descending())

    class SortFileSizeAscending : Comparator<File> by localOrder(localSize, localName)

    class SortFileSizeDescending : Comparator<File> by localOrder(localSize.descending(), localName)

    class SortFileModTimeAscending : Comparator<File> by localOrder(localTime)

    class SortFileModTimeDescending : Comparator<File> by localOrder(localTime.descending())
}

private val remoteName =
    Comparator<ExplorerItem> { left, right ->
        val locale = Locale.getDefault()
        left.name.lowercase(locale).compareTo(right.name.lowercase(locale))
    }

private val remoteSize = compareBy<ExplorerItem> { it.size }

private val remoteTime = compareBy<ExplorerItem> { it.modTime }

// Size sorts historically use case-sensitive names for remote directories only.
private val directoryName = compareBy<ExplorerItem> { it.name }

private val localName =
    Comparator<File> { left, right ->
        val locale = Locale.getDefault()
        left.name.lowercase(locale).compareTo(right.name.lowercase(locale))
    }

private val localSize = compareBy<File> { it.length() }

private val localTime = compareBy<File> { it.lastModified() }

private fun remoteOrder(
    files: Comparator<ExplorerItem>,
    directories: Comparator<ExplorerItem> = files,
): Comparator<ExplorerItem> = directoriesFirst(files, directories) { it.isDir }

private fun localOrder(
    files: Comparator<File>,
    directories: Comparator<File> = files,
): Comparator<File> = directoriesFirst(files, directories) { it.isDirectory }

private inline fun <T> directoriesFirst(
    files: Comparator<T>,
    directories: Comparator<T>,
    crossinline isDirectory: (T) -> Boolean,
): Comparator<T> =
    Comparator { left, right ->
        val leftDir = isDirectory(left)
        val rightDir = isDirectory(right)
        when {
            leftDir != rightDir -> if (leftDir) -1 else 1
            leftDir -> directories.compare(left, right)
            else -> files.compare(left, right)
        }
    }

private fun <T> Comparator<T>.descending(): Comparator<T> = Comparator { left, right -> compare(right, left) }
