package ca.pkay.rcloneexplorer.util

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder

internal const val SORT_ORDER_PREF_KEY = "ca.pkay.rcexplorer.sort_order"

/**
 * Shared sort-selection and sort-order persistence wiring for the remote explorer screens.
 *
 * Sorting itself lives in [DirectoryOrganizer]; this object only maps Android dialog IDs and the
 * legacy preference key so screens do not duplicate ids or comparator switches.
 */
internal object ExplorerSorting {
    fun readSortOrder(preferences: SharedPreferences): Int =
        preferences.getInt(SORT_ORDER_PREF_KEY, SortOrder.ALPHA_ASCENDING)

    fun writeSortOrder(
        preferences: SharedPreferences,
        sortOrder: Int,
    ) {
        if (sortOrder > 0) {
            preferences.edit().putInt(SORT_ORDER_PREF_KEY, sortOrder).apply()
        }
    }

    fun writeSortOrder(
        context: Context,
        sortOrder: Int,
    ) {
        writeSortOrder(PreferenceManager.getDefaultSharedPreferences(context), sortOrder)
    }

    fun sortTokenForSelection(
        sortById: Int,
        sortOrderId: Int,
    ): Int? {
        val field =
            when (sortById) {
                R.id.radio_sort_name -> SortField.NAME
                R.id.radio_sort_date -> SortField.DATE
                R.id.radio_sort_size -> SortField.SIZE
                else -> return null
            }
        val ascending = sortOrderId == R.id.radio_sort_ascending
        return when (field) {
            SortField.NAME -> if (ascending) SortOrder.ALPHA_ASCENDING else SortOrder.ALPHA_DESCENDING
            SortField.DATE -> if (ascending) SortOrder.MOD_TIME_ASCENDING else SortOrder.MOD_TIME_DESCENDING
            SortField.SIZE -> if (ascending) SortOrder.SIZE_ASCENDING else SortOrder.SIZE_DESCENDING
        }
    }

    fun <T : ExplorerItem> sortByDialogSelection(
        content: MutableList<T>,
        sortById: Int,
        sortOrderId: Int,
    ): Int? {
        val field =
            when (sortById) {
                R.id.radio_sort_name -> SortField.NAME
                R.id.radio_sort_date -> SortField.DATE
                R.id.radio_sort_size -> SortField.SIZE
                else -> return null
            }
        return DirectoryOrganizer.sortBySelection(
            content,
            field,
            ascending = sortOrderId == R.id.radio_sort_ascending,
        )
    }

    fun <T : ExplorerItem> sortCurrent(
        content: MutableList<T>,
        sortOrder: Int,
    ): Int = DirectoryOrganizer.sortCurrent(content, sortOrder)
}
