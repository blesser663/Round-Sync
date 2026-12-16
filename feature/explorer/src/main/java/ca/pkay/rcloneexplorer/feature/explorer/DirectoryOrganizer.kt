package ca.pkay.rcloneexplorer.feature.explorer

import java.util.Collections
import java.util.Locale

enum class SortField { NAME, DATE, SIZE }

/** Sort-order tokens shared with the explorer UI. */
object SortOrder {
    const val ALPHA_DESCENDING = 1
    const val ALPHA_ASCENDING = 2
    const val MOD_TIME_DESCENDING = 3
    const val MOD_TIME_ASCENDING = 4
    const val SIZE_DESCENDING = 5
    const val SIZE_ASCENDING = 6
}

/** Pure directory search and sorting rules used by the explorer. */
object DirectoryOrganizer {
    fun <T : ExplorerItem> filter(
        content: List<T>,
        search: String,
    ): List<T> {
        if (search.isEmpty()) return content
        val locale = Locale.getDefault()
        val needle = search.lowercase(locale)
        val matches = ArrayList<T>()
        for (item in content) {
            if (item.name.lowercase(locale).contains(needle)) {
                matches.add(item)
            }
        }
        return matches
    }

    fun <T : ExplorerItem> sortBySelection(
        content: MutableList<T>,
        field: SortField,
        ascending: Boolean,
    ): Int =
        when (field) {
            SortField.NAME -> {
                if (ascending) {
                    sortRemote(content, RemoteSort.ALPHA_ASCENDING)
                    SortOrder.ALPHA_ASCENDING
                } else {
                    sortRemote(content, RemoteSort.ALPHA_DESCENDING)
                    SortOrder.ALPHA_DESCENDING
                }
            }

            SortField.DATE -> {
                if (ascending) {
                    sortRemote(content, RemoteSort.MOD_TIME_ASCENDING)
                    SortOrder.MOD_TIME_ASCENDING
                } else {
                    sortRemote(content, RemoteSort.MOD_TIME_DESCENDING)
                    SortOrder.MOD_TIME_DESCENDING
                }
            }

            SortField.SIZE -> {
                if (ascending) {
                    sortRemote(content, RemoteSort.SIZE_ASCENDING)
                    SortOrder.SIZE_ASCENDING
                } else {
                    sortRemote(content, RemoteSort.SIZE_DESCENDING)
                    SortOrder.SIZE_DESCENDING
                }
            }
        }

    fun <T : ExplorerItem> sortCurrent(
        content: MutableList<T>,
        sortOrder: Int,
    ): Int =
        when (sortOrder) {
            SortOrder.MOD_TIME_DESCENDING -> {
                sortRemote(content, RemoteSort.MOD_TIME_DESCENDING)
                SortOrder.MOD_TIME_ASCENDING
            }

            SortOrder.MOD_TIME_ASCENDING -> {
                sortRemote(content, RemoteSort.MOD_TIME_ASCENDING)
                SortOrder.MOD_TIME_DESCENDING
            }

            SortOrder.SIZE_DESCENDING -> {
                sortRemote(content, RemoteSort.SIZE_DESCENDING)
                SortOrder.SIZE_ASCENDING
            }

            SortOrder.SIZE_ASCENDING -> {
                sortRemote(content, RemoteSort.SIZE_ASCENDING)
                SortOrder.SIZE_DESCENDING
            }

            SortOrder.ALPHA_ASCENDING -> {
                sortRemote(content, RemoteSort.ALPHA_ASCENDING)
                SortOrder.ALPHA_ASCENDING
            }

            else -> {
                sortRemote(content, RemoteSort.ALPHA_DESCENDING)
                SortOrder.ALPHA_DESCENDING
            }
        }
}

private enum class RemoteSort {
    ALPHA_ASCENDING,
    ALPHA_DESCENDING,
    SIZE_ASCENDING,
    SIZE_DESCENDING,
    MOD_TIME_ASCENDING,
    MOD_TIME_DESCENDING,
}

/**
 * Precomputed comparison keys for one sort pass. Reading item metadata and
 * lowercasing names once per item keeps comparators free of repeated
 * allocations and property lookups during O(n log n) comparisons.
 */
private class AlphaSortEntry<T : ExplorerItem>(
    val item: T,
    val isDir: Boolean,
    val loweredName: String,
)

private class SizeSortEntry<T : ExplorerItem>(
    val item: T,
    val isDir: Boolean,
    val name: String,
    val size: Long,
)

private class TimeSortEntry<T : ExplorerItem>(
    val item: T,
    val isDir: Boolean,
    val modTime: Long,
)

private fun <T : ExplorerItem> sortRemote(
    content: MutableList<T>,
    sort: RemoteSort,
) {
    if (content.size < 2) return
    when (sort) {
        RemoteSort.ALPHA_ASCENDING -> sortAlpha(content, ascending = true)
        RemoteSort.ALPHA_DESCENDING -> sortAlpha(content, ascending = false)
        RemoteSort.SIZE_ASCENDING -> sortSize(content, ascending = true)
        RemoteSort.SIZE_DESCENDING -> sortSize(content, ascending = false)
        RemoteSort.MOD_TIME_ASCENDING -> sortTime(content, ascending = true)
        RemoteSort.MOD_TIME_DESCENDING -> sortTime(content, ascending = false)
    }
}

private fun <T : ExplorerItem> sortAlpha(
    content: MutableList<T>,
    ascending: Boolean,
) {
    val locale = Locale.getDefault()
    val entries = ArrayList<AlphaSortEntry<T>>(content.size)
    for (item in content) {
        entries.add(
            AlphaSortEntry(
                item = item,
                isDir = item.isDir,
                loweredName = item.name.lowercase(locale),
            ),
        )
    }
    val comparator =
        if (ascending) {
            Comparator<AlphaSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else {
                    left.loweredName.compareTo(right.loweredName)
                }
            }
        } else {
            Comparator<AlphaSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else {
                    right.loweredName.compareTo(left.loweredName)
                }
            }
        }
    Collections.sort(entries, comparator)
    for (index in entries.indices) {
        content[index] = entries[index].item
    }
}

private fun <T : ExplorerItem> sortSize(
    content: MutableList<T>,
    ascending: Boolean,
) {
    val entries = ArrayList<SizeSortEntry<T>>(content.size)
    for (item in content) {
        entries.add(
            SizeSortEntry(
                item = item,
                isDir = item.isDir,
                name = item.name,
                size = item.size,
            ),
        )
    }
    val comparator =
        if (ascending) {
            Comparator<SizeSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else if (left.isDir) {
                    left.name.compareTo(right.name)
                } else {
                    left.size.compareTo(right.size)
                }
            }
        } else {
            Comparator<SizeSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else if (left.isDir) {
                    left.name.compareTo(right.name)
                } else {
                    right.size.compareTo(left.size)
                }
            }
        }
    Collections.sort(entries, comparator)
    for (index in entries.indices) {
        content[index] = entries[index].item
    }
}

private fun <T : ExplorerItem> sortTime(
    content: MutableList<T>,
    ascending: Boolean,
) {
    val entries = ArrayList<TimeSortEntry<T>>(content.size)
    for (item in content) {
        entries.add(
            TimeSortEntry(
                item = item,
                isDir = item.isDir,
                modTime = item.modTime,
            ),
        )
    }
    val comparator =
        if (ascending) {
            Comparator<TimeSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else {
                    left.modTime.compareTo(right.modTime)
                }
            }
        } else {
            Comparator<TimeSortEntry<T>> { left, right ->
                if (left.isDir != right.isDir) {
                    if (left.isDir) -1 else 1
                } else {
                    right.modTime.compareTo(left.modTime)
                }
            }
        }
    Collections.sort(entries, comparator)
    for (index in entries.indices) {
        content[index] = entries[index].item
    }
}
