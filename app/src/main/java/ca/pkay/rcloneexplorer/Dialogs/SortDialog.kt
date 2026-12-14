package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import android.widget.RadioGroup

class SortDialog : DialogFragment() {
    fun interface OnClickListener {
        fun onPositiveButtonClick(sortById: Int, sortOrderId: Int)
    }

    companion object {
        const val ALPHA_DESCENDING = 1
        const val ALPHA_ASCENDING = 2
        const val MOD_TIME_DESCENDING = 3
        const val MOD_TIME_ASCENDING = 4
        const val SIZE_DESCENDING = 5
        const val SIZE_ASCENDING = 6
    }

    fun setTitle(title: Int) = apply { options.putInt("title", title) }
    fun setPositiveButton(text: Int) = apply { options.putInt("positiveText", text) }
    fun setNegativeButton(text: Int) = apply { options.putInt("negativeText", text) }
    fun setSortOrder(order: Int) = apply { options.putInt("sortOrder", order) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: savedInstanceState ?: Bundle.EMPTY
        val row = dialogView(R.layout.dialog_sort)
        val field = row.findViewById<RadioGroup>(R.id.radio_group_sort_by)
        val direction = row.findViewById<RadioGroup>(R.id.radio_group_sort_order)
        val sort = sortSelection(state.getInt("sortOrder"))
        field.check(sort.first)
        direction.check(sort.second)
        val builder = dialogBuilder(row)
        val title = state.getInt("title")
        val positive = state.getInt("positiveText")
        val negative = state.getInt("negativeText")
        if (title > 0) builder.setTitle(title)
        if (positive > 0) builder.setPositiveButton(positive) { _, _ ->
            host<OnClickListener>().onPositiveButtonClick(field.checkedRadioButtonId, direction.checkedRadioButtonId)
        }
        if (negative > 0) builder.setNeutralButton(negative, null)
        return builder.create()
    }
}

internal fun sortSelection(order: Int): Pair<Int, Int> {
    val field = when (order) {
        SortDialog.MOD_TIME_DESCENDING, SortDialog.MOD_TIME_ASCENDING -> R.id.radio_sort_date
        SortDialog.SIZE_DESCENDING, SortDialog.SIZE_ASCENDING -> R.id.radio_sort_size
        else -> R.id.radio_sort_name
    }
    val direction = when (order) {
        SortDialog.ALPHA_DESCENDING, SortDialog.MOD_TIME_DESCENDING, SortDialog.SIZE_DESCENDING ->
            R.id.radio_sort_descending
        else -> R.id.radio_sort_ascending
    }
    return field to direction
}
