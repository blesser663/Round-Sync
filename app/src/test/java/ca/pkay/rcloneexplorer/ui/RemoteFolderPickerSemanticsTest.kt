package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerSemanticsTest {
    @Test
    fun selectionModeRowsExposeSelectedState() {
        val selected =
            Modifier
                .remotePickerRowSemantics(selectionMode = true, isSelected = true)
                .singleSemanticsConfiguration()
        assertTrue(selected[SemanticsProperties.Selected])

        val notSelected =
            Modifier
                .remotePickerRowSemantics(selectionMode = true, isSelected = false)
                .singleSemanticsConfiguration()
        assertFalse(notSelected[SemanticsProperties.Selected])
    }

    @Test
    fun normalBrowsingRowsDoNotReportSelectionState() {
        assertTrue(
            Modifier
                .remotePickerRowSemantics(selectionMode = false, isSelected = false)
                .semanticsConfigurations()
                .isEmpty(),
        )
    }
}
