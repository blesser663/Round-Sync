package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveActionFabSemanticsTest {
    @Test
    fun disabledFabIsReportedAsDisabledWithoutClickAction() {
        val config = Modifier.disabledFabSemantics("Save").singleSemanticsConfiguration()

        assertTrue(config.contains(SemanticsProperties.Disabled))
        assertEquals(listOf("Save"), config[SemanticsProperties.ContentDescription])
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertFalse(config.contains(SemanticsActions.OnClick))
        assertTrue(config.isClearingSemantics)
    }
}
