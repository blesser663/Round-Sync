package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R

class SortDialog : DialogFragment() {
    fun interface OnClickListener {
        fun onPositiveButtonClick(
            sortById: Int,
            sortOrderId: Int,
        )
    }

    companion object {
        const val ALPHA_DESCENDING = 1
        const val ALPHA_ASCENDING = 2
        const val MOD_TIME_DESCENDING = 3
        const val MOD_TIME_ASCENDING = 4
        const val SIZE_DESCENDING = 5
        const val SIZE_ASCENDING = 6

        private const val KEY_SORT_BY = "agent2_sort_by"
        private const val KEY_SORT_ORDER = "agent2_sort_order"
    }

    private var selectedSortById by mutableStateOf(R.id.radio_sort_name)
    private var selectedSortOrderId by mutableStateOf(R.id.radio_sort_ascending)

    fun setTitle(title: Int) = apply { options.putInt("title", title) }

    fun setPositiveButton(text: Int) = apply { options.putInt("positiveText", text) }

    fun setNegativeButton(text: Int) = apply { options.putInt("negativeText", text) }

    fun setSortOrder(order: Int) = apply { options.putInt("sortOrder", order) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: savedInstanceState ?: Bundle.EMPTY
        val initialSelection = sortSelection(state.getInt("sortOrder"))
        selectedSortById = savedInstanceState?.getInt(KEY_SORT_BY, initialSelection.first) ?: initialSelection.first
        selectedSortOrderId =
            savedInstanceState?.getInt(KEY_SORT_ORDER, initialSelection.second) ?: initialSelection.second
        val title = state.getInt("title")
        val positive = state.getInt("positiveText")
        val negative = state.getInt("negativeText")

        return composeDialog {
            if (title > 0) DialogTitle(getString(title))
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DialogRadioOption(
                    label = stringResource(R.string.sort_by_name),
                    selected = selectedSortById == R.id.radio_sort_name,
                    onClick = { selectedSortById = R.id.radio_sort_name },
                )
                DialogRadioOption(
                    label = stringResource(R.string.sort_by_date_modified),
                    selected = selectedSortById == R.id.radio_sort_date,
                    onClick = { selectedSortById = R.id.radio_sort_date },
                )
                DialogRadioOption(
                    label = stringResource(R.string.sort_by_size),
                    selected = selectedSortById == R.id.radio_sort_size,
                    onClick = { selectedSortById = R.id.radio_sort_size },
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DialogRadioOption(
                    label = stringResource(R.string.sort_ascending),
                    selected = selectedSortOrderId == R.id.radio_sort_ascending,
                    onClick = { selectedSortOrderId = R.id.radio_sort_ascending },
                )
                DialogRadioOption(
                    label = stringResource(R.string.sort_descending),
                    selected = selectedSortOrderId == R.id.radio_sort_descending,
                    onClick = { selectedSortOrderId = R.id.radio_sort_descending },
                )
            }
            DialogButtons(
                negativeText = negative.takeIf { it > 0 }?.let { getString(it) },
                positiveText = positive.takeIf { it > 0 }?.let { getString(it) },
                onNegative = { dismiss() },
                onPositive = {
                    host<OnClickListener>().onPositiveButtonClick(selectedSortById, selectedSortOrderId)
                    dismiss()
                },
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SORT_BY, selectedSortById)
        outState.putInt(KEY_SORT_ORDER, selectedSortOrderId)
    }
}

internal fun sortSelection(order: Int): Pair<Int, Int> {
    val field =
        when (order) {
            SortDialog.MOD_TIME_DESCENDING, SortDialog.MOD_TIME_ASCENDING -> R.id.radio_sort_date
            SortDialog.SIZE_DESCENDING, SortDialog.SIZE_ASCENDING -> R.id.radio_sort_size
            else -> R.id.radio_sort_name
        }
    val direction =
        when (order) {
            SortDialog.ALPHA_DESCENDING, SortDialog.MOD_TIME_DESCENDING, SortDialog.SIZE_DESCENDING -> {
                R.id.radio_sort_descending
            }

            else -> {
                R.id.radio_sort_ascending
            }
        }
    return field to direction
}
