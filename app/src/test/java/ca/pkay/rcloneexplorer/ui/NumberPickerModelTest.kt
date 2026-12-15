package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Dialogs.NumberPickerDialog
import ca.pkay.rcloneexplorer.Dialogs.pickerUnits
import org.junit.Assert.assertEquals
import org.junit.Test

class NumberPickerModelTest {
    @Test
    fun pickerUnitsPreserveLabelsAndIds() {
        assertEquals(
            listOf("seconds" to 20, "minutes" to 21, "hours" to 22),
            pickerUnits(NumberPickerDialog.UNITS_TIME),
        )
        assertEquals(
            listOf("MB" to 10, "GB" to 11),
            pickerUnits(NumberPickerDialog.UNITS_STORAGE),
        )
        assertEquals(listOf("" to -1), pickerUnits(-1))
    }

    @Test
    fun valuesClampToSupportedRange() {
        assertEquals(1, clampNumberPickerValue(-10))
        assertEquals(1, clampNumberPickerValue(0))
        assertEquals(500, clampNumberPickerValue(500))
        assertEquals(1000, clampNumberPickerValue(1000))
        assertEquals(1000, clampNumberPickerValue(1001))
    }

    @Test
    fun inputFilteringAndCommitPreserveValidNumber() {
        val initial = NumberPickerUiState(number = 7, inputText = "7")
        val filtered = updateNumberPickerInput(initial, "1a2b")
        assertEquals("12", filtered.inputText)
        assertEquals(12, filtered.number)
        val tooLarge = updateNumberPickerInput(initial, "5000")
        assertEquals("5000", tooLarge.inputText)
        assertEquals(1000, tooLarge.number)
        val empty = updateNumberPickerInput(initial, "")
        assertEquals("", empty.inputText)
        assertEquals(7, empty.number)
        assertEquals("7", commitNumberPickerInput(empty).inputText)
    }

    @Test
    fun unitSelectorDescriptionIncludesContextAndSelectedUnit() {
        assertEquals(
            "Select unit: MB",
            unitSelectorContentDescription(
                selectedLabel = "MB",
                fallbackDescription = "Select unit",
                selectedFormat = "Select unit: MB",
            ),
        )
        assertEquals(
            "Select unit",
            unitSelectorContentDescription(
                selectedLabel = "",
                fallbackDescription = "Select unit",
                selectedFormat = "Select unit: ",
            ),
        )
    }

    @Test
    fun unitSelectorSemanticsExposeRoleStateAndContextualDescription() {
        val config =
            Modifier
                .unitSelectorSemantics(description = "Select unit: MB", stateText = "Collapsed")
                .singleSemanticsConfiguration()

        assertEquals(listOf("Select unit: MB"), config[SemanticsProperties.ContentDescription])
        assertEquals("Collapsed", config[SemanticsProperties.StateDescription])
        assertEquals(Role.DropdownList, config[SemanticsProperties.Role])
    }
}
