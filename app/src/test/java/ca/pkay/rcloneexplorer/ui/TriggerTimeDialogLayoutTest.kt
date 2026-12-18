package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TriggerTimeDialogLayoutTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        Settings.System.putString(
            RuntimeEnvironment.getApplication().contentResolver,
            Settings.System.TIME_12_24,
            "12",
        )
    }

    private fun launch(content: @Composable () -> Unit): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.composeView.setContent {
                    RoundSyncTheme(darkTheme = false, dynamicColor = false) {
                        content()
                    }
                }
                flushComposeTasks(24)
            }

    private fun triggerCallbacks() =
        TriggerEditorCallbacks(
            onTitleChange = {},
            onEnabledChange = {},
            onTypeSelected = {},
            onIntervalSelected = {},
            onTimeChange = { _, _ -> },
            onWeekdayChange = { _, _ -> },
            onTargetTaskSelected = {},
            onSave = {},
        )

    private fun openTimeDialog(): List<SemanticsNode> {
        val activity =
            launch {
                TriggerEditorScreen(
                    state =
                        TriggerEditorViewModel.UiState(
                            loading = false,
                            title = "Nightly schedule",
                            time = 120,
                            tasks = listOf(Task(1).apply { title = "Nightly backup" }),
                            targetTaskId = 1L,
                        ),
                    callbacks = triggerCallbacks(),
                    onBack = {},
                )
            }
        val timeLabel = activity.getString(R.string.trigger_time_label)
        val timeRow =
            activity.composeView
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasText(timeLabel) && it.config.contains(SemanticsActions.OnClick) }
        assertNotNull("Time picker row should be clickable", timeRow)
        assertTrue("Time picker row click should be handled", timeRow!!.click())
        flushComposeTasks(24)
        shadowOf(Looper.getMainLooper()).idle()

        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Time dialog should be shown", dialog)
        val decor = requireNotNull(dialog.window).decorView
        val ownerView =
            findSemanticsOwnerView(decor)
                ?: error("Compose semantics owner view not found in time dialog")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = owner.unmergedRootSemanticsNode

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return flatten(root)
    }

    private fun findSemanticsOwnerView(view: View): View? =
        if (view.javaClass.methods.any { it.name == "getSemanticsOwner" }) {
            view
        } else if (view is ViewGroup) {
            (0 until view.childCount)
                .asSequence()
                .mapNotNull { findSemanticsOwnerView(view.getChildAt(it)) }
                .firstOrNull()
        } else {
            null
        }

    @Test
    @Config(qualifiers = "w640dp-h360dp")
    fun compactHeightTimeDialogUsesTextInputInsteadOfClippedDial() {
        val nodes = openTimeDialog()
        assertTrue(
            "Short landscape dialogs should render editable time fields",
            nodes.any { it.config.contains(SemanticsProperties.EditableText) },
        )
        assertFalse(
            "Short landscape dialogs should not render the clipped clock dial",
            nodes.any { node -> node.contentDescriptions().any { it.contains("o'clock") } },
        )
        assertTrue(
            "Compact time input dialog must keep its actions accessible",
            nodes.any { it.hasText("Cancel") } && nodes.any { it.hasText("Select") },
        )
    }

    @Test
    fun compactTimeInputThresholdSwitchesAtSixHundredFortyDp() {
        assertTrue(shouldUseCompactTimeInput(639))
        assertFalse(shouldUseCompactTimeInput(640))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideTimeDialogUsesVerticalDialInsideDialogWindow() {
        val nodes = openTimeDialog()
        val dialNumbers = nodes.filter { node -> node.contentDescriptions().any { it.contains("o'clock") } }
        assertTrue(
            "Tall wide dialogs should keep the clock dial",
            dialNumbers.isNotEmpty(),
        )
        assertFalse(
            "Tall wide dialogs should not switch to editable time fields",
            nodes.any { it.config.contains(SemanticsProperties.EditableText) },
        )
        val hourSelector =
            nodes.first { node -> node.contentDescriptions().contains("Select hour") }
        val twelveOClock =
            nodes.first { node -> node.contentDescriptions().any { it.contains("12 o'clock") } }
        assertTrue(
            "Wide dialogs must stack the clock below the time display, " +
                "hourSelector=${hourSelector.boundsInRoot}, twelve=${twelveOClock.boundsInRoot}",
            twelveOClock.boundsInRoot.top >= hourSelector.boundsInRoot.bottom - 1f,
        )
        val dialogRight = nodes.first().boundsInRoot.right
        assertTrue(
            "Vertical dial numbers must stay inside the dialog window, dialogRight=$dialogRight, " +
                "dialNumbers=${dialNumbers.map { it.contentDescriptions() to it.boundsInRoot }}",
            dialNumbers.all { it.boundsInRoot.left >= 0f && it.boundsInRoot.right <= dialogRight },
        )
    }

    @Test
    @Config(qualifiers = "w411dp-h851dp")
    fun portraitTimeDialogKeepsVerticalDial() {
        val nodes = openTimeDialog()
        assertTrue(
            "Portrait dialogs should keep the clock dial",
            nodes.any { node -> node.contentDescriptions().any { it.contains("o'clock") } },
        )
        assertFalse(
            "Portrait dialogs should not switch to editable time fields",
            nodes.any { it.config.contains(SemanticsProperties.EditableText) },
        )
    }
}
