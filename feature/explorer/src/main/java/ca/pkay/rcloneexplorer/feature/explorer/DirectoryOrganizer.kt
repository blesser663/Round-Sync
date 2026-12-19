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

private const val SEARCH_CANCELLATION_CHECK_MASK = 63

/** Pure directory search and sorting rules used by the explorer. */
object DirectoryOrganizer {
    /**
     * Precomputed lowercased item keys for repeated filtering over one listing.
     * Building the keys once avoids lowercasing every name on each keystroke.
     */
    class SearchKeyIndex<T : ExplorerItem> internal constructor(
        val items: List<T>,
        private val keys: Array<String>,
        val locale: Locale,
    ) {
        val size: Int
            get() = items.size

        fun filter(
            search: String,
            cancellationCheck: () -> Unit = {},
        ): List<T> {
            if (search.isEmpty()) return items
            val needle = search.lowercase(locale)
            val matches = ArrayList<T>(items.size)
            for (index in items.indices) {
                if ((index and SEARCH_CANCELLATION_CHECK_MASK) == 0) {
                    cancellationCheck()
                }
                if (keys[index].contains(needle)) {
                    matches.add(items[index])
                }
            }
            return matches
        }
    }

    fun <T : ExplorerItem> searchIndex(
        content: List<T>,
        locale: Locale = Locale.getDefault(),
        cancellationCheck: () -> Unit = {},
    ): SearchKeyIndex<T> {
        val keys =
            Array(content.size) { index ->
                if ((index and SEARCH_CANCELLATION_CHECK_MASK) == 0) {
                    cancellationCheck()
                }
                content[index].name.lowercase(locale)
            }
        return SearchKeyIndex(content, keys, locale)
    }

    fun <T : ExplorerItem> filter(
        content: List<T>,
        search: String,
        cancellationCheck: () -> Unit = {},
    ): List<T> {
        if (search.isEmpty()) return content
        val locale = Locale.getDefault()
        val needle = search.lowercase(locale)
        val matches = ArrayList<T>(content.size)
        for (index in content.indices) {
            if ((index and SEARCH_CANCELLATION_CHECK_MASK) == 0) {
                cancellationCheck()
            }
            if (content[index].name.lowercase(locale).contains(needle)) {
                matches.add(content[index])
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
    // Size sorts only compare directory names and file sizes, so an in-place stable
    // sort avoids allocating one entry object per item.
    Collections.sort(
        content,
        Comparator { left, right ->
            if (left.isDir != right.isDir) {
                if (left.isDir) -1 else 1
            } else if (left.isDir) {
                left.name.compareTo(right.name)
            } else if (ascending) {
                left.size.compareTo(right.size)
            } else {
                right.size.compareTo(left.size)
            }
        },
    )
}

private fun <T : ExplorerItem> sortTime(
    content: MutableList<T>,
    ascending: Boolean,
) {
    // Modification time is already stored on each item; sort in place without
    // allocating per-item keys.
    Collections.sort(
        content,
        Comparator { left, right ->
            if (left.isDir != right.isDir) {
                if (left.isDir) -1 else 1
            } else if (ascending) {
                left.modTime.compareTo(right.modTime)
            } else {
                right.modTime.compareTo(left.modTime)
            }
        },
    )
}
