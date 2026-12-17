package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import kotlin.math.roundToInt

@Composable
internal fun NumberPickerContent(
    state: NumberPickerUiState,
    units: List<Pair<String, Int>>,
    onStateChange: (NumberPickerUiState) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NumberInputRow(
            state = state,
            onStateChange = onStateChange,
        )
        Slider(
            value = state.number.toFloat(),
            onValueChange = { value ->
                val next = clampNumberPickerValue(value.roundToInt())
                onStateChange(state.copy(number = next, inputText = next.toString()))
            },
            valueRange = NUMBER_PICKER_MIN.toFloat()..NUMBER_PICKER_MAX.toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )
        UnitSelector(
            state = state,
            units = units,
            onStateChange = onStateChange,
        )
    }
}

@Composable
private fun NumberInputRow(
    state: NumberPickerUiState,
    onStateChange: (NumberPickerUiState) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val decreaseLabel = stringResource(R.string.a11y_decrease_value)
    val increaseLabel = stringResource(R.string.a11y_increase_value)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = {
                val next = clampNumberPickerValue(state.number - 1)
                onStateChange(state.copy(number = next, inputText = next.toString()))
            },
            enabled = state.number > NUMBER_PICKER_MIN,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.semantics { contentDescription = decreaseLabel },
        ) {
            Text(text = "-", modifier = Modifier.clearAndSetSemantics {})
        }
        OutlinedTextField(
            value = state.inputText,
            onValueChange = { onStateChange(updateNumberPickerInput(state, it)) },
            modifier =
                Modifier
                    .weight(1f)
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused) {
                            onStateChange(commitNumberPickerInput(state))
                        }
                    },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        )
        OutlinedButton(
            onClick = {
                val next = clampNumberPickerValue(state.number + 1)
                onStateChange(state.copy(number = next, inputText = next.toString()))
            },
            enabled = state.number < NUMBER_PICKER_MAX,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.semantics { contentDescription = increaseLabel },
        ) {
            Text(text = "+", modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

internal fun unitSelectorContentDescription(
    selectedLabel: String,
    fallbackDescription: String,
    selectedFormat: String,
): String = if (selectedLabel.isBlank()) fallbackDescription else selectedFormat

internal fun Modifier.unitSelectorSemantics(
    description: String,
    stateText: String,
): Modifier =
    semantics {
        role = Role.DropdownList
        contentDescription = description
        stateDescription = stateText
    }

@Composable
private fun UnitSelector(
    state: NumberPickerUiState,
    units: List<Pair<String, Int>>,
    onStateChange: (NumberPickerUiState) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = units.getOrNull(state.selectedUnitIndex)?.first.orEmpty()
    val expandedLabel = stringResource(R.string.agent3_dropdown_expanded)
    val collapsedLabel = stringResource(R.string.agent3_dropdown_collapsed)
    val unitSelectorLabel = stringResource(R.string.a11y_unit_selector)
    val selectedUnitLabel = stringResource(R.string.a11y_unit_selector_with_value, selectedLabel)
    val unitSelectorDescription =
        unitSelectorContentDescription(
            selectedLabel = selectedLabel,
            fallbackDescription = unitSelectorLabel,
            selectedFormat = selectedUnitLabel,
        )
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = MaterialTheme.shapes.small,
            modifier =
                Modifier.unitSelectorSemantics(
                    description = unitSelectorDescription,
                    stateText = if (expanded) expandedLabel else collapsedLabel,
                ),
        ) {
            Text(text = selectedLabel)
            Text(text = " ▾", modifier = Modifier.clearAndSetSemantics {})
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            units.forEachIndexed { index, unit ->
                DropdownMenuItem(
                    text = { Text(text = unit.first) },
                    onClick = {
                        expanded = false
                        onStateChange(state.copy(selectedUnitIndex = index))
                    },
                )
            }
        }
    }
}
