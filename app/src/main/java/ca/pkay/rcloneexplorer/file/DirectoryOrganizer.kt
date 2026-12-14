package ca.pkay.rcloneexplorer.file

import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import java.util.Collections
import java.util.Locale

/** Pure directory search and sorting rules used by the explorer. */
internal object DirectoryOrganizer {
    fun filter(content: List<FileItem>, search: String): List<FileItem> {
        if (search.isEmpty()) return content
        val needle = search.lowercase(Locale.getDefault())
        return content.filter { it.name.lowercase(Locale.getDefault()).contains(needle) }
    }

    fun sortBySelection(content: MutableList<FileItem>, sortById: Int, sortOrderId: Int): Int {
        return when (sortById) {
            R.id.radio_sort_name -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(content, FileComparators.SortAlphaAscending())
                    SortDialog.ALPHA_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortAlphaDescending())
                    SortDialog.ALPHA_DESCENDING
                }
            }
            R.id.radio_sort_date -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(content, FileComparators.SortModTimeAscending())
                    SortDialog.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortModTimeDescending())
                    SortDialog.MOD_TIME_DESCENDING
                }
            }
            R.id.radio_sort_size -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(content, FileComparators.SortSizeAscending())
                    SortDialog.SIZE_ASCENDING
                } else {
                    Collections.sort(content, FileComparators.SortSizeDescending())
                    SortDialog.SIZE_DESCENDING
                }
            }
            else -> return SortDialog.ALPHA_DESCENDING
        }
    }

    fun sortCurrent(content: MutableList<FileItem>, sortOrder: Int): Int {
        val nextOrder = when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(content, FileComparators.SortModTimeDescending())
                SortDialog.MOD_TIME_ASCENDING
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(content, FileComparators.SortModTimeAscending())
                SortDialog.MOD_TIME_DESCENDING
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(content, FileComparators.SortSizeDescending())
                SortDialog.SIZE_ASCENDING
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(content, FileComparators.SortSizeAscending())
                SortDialog.SIZE_DESCENDING
            }
            SortDialog.ALPHA_ASCENDING -> {
                Collections.sort(content, FileComparators.SortAlphaAscending())
                SortDialog.ALPHA_ASCENDING
            }
            else -> {
                Collections.sort(content, FileComparators.SortAlphaDescending())
                SortDialog.ALPHA_DESCENDING
            }
        }
        return nextOrder
    }
}
