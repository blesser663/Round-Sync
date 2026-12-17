package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareDestinationScreenSemanticsTest {
    @Test
    fun directoryRowsApplyClickableActionWithOpenFolderLabel() {
        var opened = false
        var capturedLabel: String? = null
        var capturedAction: (() -> Unit)? = null
        val actual =
            Modifier.shareDestinationRowSemantics(
                isDirectory = true,
                openFolderLabel = "Open folder",
                onOpenFolder = { opened = true },
                clickableFactory = { label, onClick ->
                    capturedLabel = label
                    capturedAction = onClick
                    Modifier.semantics { role = Role.Button }
                },
            )

        assertEquals("Open folder", capturedLabel)
        capturedAction?.invoke()
        assertTrue(opened)
        assertEquals(Role.Button, actual.singleSemanticsConfiguration()[SemanticsProperties.Role])
    }

    @Test
    fun directoryRowsDefaultToClickableModifier() {
        val modifier =
            Modifier.shareDestinationRowSemantics(
                isDirectory = true,
                openFolderLabel = "Open folder",
                onOpenFolder = {},
            )

        assertNotEquals(Modifier, modifier)
    }

    @Test
    fun fileRowsRemainNonClickableAndReportDisabledState() {
        val modifier =
            Modifier.shareDestinationRowSemantics(
                isDirectory = false,
                openFolderLabel = "Open folder",
                onOpenFolder = {},
            )

        val config = modifier.singleSemanticsConfiguration()
        assertTrue(config.contains(SemanticsProperties.Disabled))
        assertFalse(config.contains(SemanticsActions.OnClick))
    }
}
