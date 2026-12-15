package ca.pkay.rcloneexplorer.ui

internal const val NUMBER_PICKER_MIN = 1
internal const val NUMBER_PICKER_MAX = 1000

internal data class NumberPickerUiState(
    val number: Int = NUMBER_PICKER_MIN,
    val inputText: String = NUMBER_PICKER_MIN.toString(),
    val selectedUnitIndex: Int = 0,
)

internal fun clampNumberPickerValue(value: Int): Int = value.coerceIn(NUMBER_PICKER_MIN, NUMBER_PICKER_MAX)

internal fun updateNumberPickerInput(
    state: NumberPickerUiState,
    rawInput: String,
): NumberPickerUiState {
    val digits = rawInput.filter { it in '0'..'9' }.take(4)
    val parsed = digits.toIntOrNull()
    val number = parsed?.let(::clampNumberPickerValue) ?: state.number
    return state.copy(inputText = digits, number = number)
}

internal fun commitNumberPickerInput(state: NumberPickerUiState): NumberPickerUiState =
    state.copy(inputText = state.number.toString())
