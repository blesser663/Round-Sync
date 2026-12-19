package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.ui.NumberPickerContent
import ca.pkay.rcloneexplorer.ui.NumberPickerUiState
import ca.pkay.rcloneexplorer.ui.clampNumberPickerValue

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
        fun onValueSelected(
            tag: String?,
            number: Int,
            units: Int,
        )
    }

    private var state by mutableStateOf(NumberPickerUiState())

    fun setTitle(title: Int) = apply { options.putInt("title", title) }

    fun setNumberUnits(units: Int) = apply { options.putInt("units", units) }

    fun setDefaultValue(value: Int) = apply { options.putInt("value", value) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = arguments ?: Bundle.EMPTY
        val units = pickerUnits(args.getInt("units"))
        val initialValue =
            clampNumberPickerValue(savedInstanceState?.getInt("number") ?: args.getInt("value"))
        state =
            NumberPickerUiState(
                number = initialValue,
                inputText = initialValue.toString(),
            )
        val title = args.getInt("title")
        return composeDialog {
            if (title > 0) DialogTitle(getString(title))
            RoundSyncSectionCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
            ) {
                NumberPickerContent(
                    state = state,
                    units = units,
                    onStateChange = { state = it },
                )
            }
            DialogButtons(
                negativeText = null,
                positiveText = getString(R.string.select),
                onNegative = {},
                onPositive = {
                    val unit = units.getOrNull(state.selectedUnitIndex) ?: units.first()
                    host<OnValueSelected>().onValueSelected(tag, state.number, unit.second)
                    dismiss()
                },
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("number", state.number)
    }
}

internal fun pickerUnits(group: Int) =
    when (group) {
        NumberPickerDialog.UNITS_TIME -> {
            listOf(
                "seconds" to NumberPickerDialog.UNITS_S,
                "minutes" to NumberPickerDialog.UNITS_M,
                "hours" to NumberPickerDialog.UNITS_H,
            )
        }

        NumberPickerDialog.UNITS_STORAGE -> {
            listOf(
                "MB" to NumberPickerDialog.UNITS_MB,
                "GB" to NumberPickerDialog.UNITS_GB,
            )
        }

        else -> {
            listOf("" to -1)
        }
    }
