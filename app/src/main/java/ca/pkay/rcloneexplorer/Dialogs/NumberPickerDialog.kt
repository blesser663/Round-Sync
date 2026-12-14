package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import android.widget.ArrayAdapter
import android.widget.NumberPicker
import android.widget.Spinner

class NumberPickerDialog : DialogFragment() {
    companion object {
        const val UNITS_STORAGE = 0
        const val UNITS_TIME = 1
        const val UNITS_MB = 10
        const val UNITS_GB = 11
        const val UNITS_S = 20
        const val UNITS_M = 21
        const val UNITS_H = 22
    }

    fun interface OnValueSelected {
        fun onValueSelected(tag: String?, number: Int, units: Int)
    }

    fun setTitle(title: Int) = apply { options.putInt("title", title) }
    fun setNumberUnits(units: Int) = apply { options.putInt("units", units) }
    fun setDefaultValue(value: Int) = apply { options.putInt("value", value) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: Bundle.EMPTY
        val row = dialogView(R.layout.dialog_number_picker)
        val picker = row.findViewById<NumberPicker>(R.id.number_picker)
        picker.minValue = 1
        picker.maxValue = 1000
        picker.value = (savedInstanceState?.getInt("number") ?: state.getInt("value")).coerceIn(1, 1000)
        val units = pickerUnits(state.getInt("units"))
        val spinner = row.findViewById<Spinner>(R.id.spinner)
        spinner.adapter = ArrayAdapter(requireContext(), R.layout.spinner_dropdown_item, units.map { it.first })
        val builder = dialogBuilder(row)
        val title = state.getInt("title")
        if (title > 0) builder.setTitle(title)
        return builder.setPositiveButton(R.string.select) { _, _ ->
            picker.clearFocus()
            host<OnValueSelected>().onValueSelected(tag, picker.value, units[spinner.selectedItemPosition].second)
        }.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dialog?.findViewById<NumberPicker>(R.id.number_picker)?.let { outState.putInt("number", it.value) }
    }
}

internal fun pickerUnits(group: Int) = when (group) {
    NumberPickerDialog.UNITS_TIME -> listOf(
        "seconds" to NumberPickerDialog.UNITS_S,
        "minutes" to NumberPickerDialog.UNITS_M,
        "hours" to NumberPickerDialog.UNITS_H
    )
    NumberPickerDialog.UNITS_STORAGE -> listOf("MB" to NumberPickerDialog.UNITS_MB, "GB" to NumberPickerDialog.UNITS_GB)
    else -> listOf("" to -1)
}
