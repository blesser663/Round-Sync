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
    fun <T : ExplorerItem> filter(content: List<T>, search: String): List<T> {
        if (search.isEmpty()) return content
        val needle = search.lowercase(Locale.getDefault())
        return content.filter { it.name.lowercase(Locale.getDefault()).contains(needle) }
    }

    fun <T : ExplorerItem> sortBySelection(
        content: MutableList<T>,
        field: SortField,
        ascending: Boolean
    ): Int {
        return when (field) {
            SortField.NAME -> {
                if (ascending) {
                    Collections.sort(content, FileComparators.SortAlphaAscending())
                    SortOrder.ALPHA_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortAlphaDescending())
                    SortOrder.ALPHA_DESCENDING
                }
            }
            SortField.DATE -> {
                if (ascending) {
                    Collections.sort(content, FileComparators.SortModTimeAscending())
                    SortOrder.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortModTimeDescending())
                    SortOrder.MOD_TIME_DESCENDING
                }
            }
            SortField.SIZE -> {
                if (ascending) {
                    Collections.sort(content, FileComparators.SortSizeAscending())
                    SortOrder.SIZE_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortSizeDescending())
                    SortOrder.SIZE_DESCENDING
                }
            }
        }
    }

    fun <T : ExplorerItem> sortCurrent(content: MutableList<T>, sortOrder: Int): Int {
        return when (sortOrder) {
            SortOrder.MOD_TIME_DESCENDING -> {
                Collections.sort(content, FileComparators.SortModTimeDescending())
                SortOrder.MOD_TIME_ASCENDING
            }
            SortOrder.MOD_TIME_ASCENDING -> {
                Collections.sort(content, FileComparators.SortModTimeAscending())
                SortOrder.MOD_TIME_DESCENDING
            }
            SortOrder.SIZE_DESCENDING -> {
                Collections.sort(content, FileComparators.SortSizeDescending())
                SortOrder.SIZE_ASCENDING
            }
            SortOrder.SIZE_ASCENDING -> {
                Collections.sort(content, FileComparators.SortSizeAscending())
                SortOrder.SIZE_DESCENDING
            }
            SortOrder.ALPHA_ASCENDING -> {
                Collections.sort(content, FileComparators.SortAlphaAscending())
                SortOrder.ALPHA_ASCENDING
            }
            else -> {
                Collections.sort(content, FileComparators.SortAlphaDescending())
                SortOrder.ALPHA_DESCENDING
            }
        }
    }
}
