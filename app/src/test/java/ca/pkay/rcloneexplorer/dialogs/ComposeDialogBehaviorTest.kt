package ca.pkay.rcloneexplorer.dialogs

import android.app.Activity
import android.os.Looper
import android.text.InputType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.PasswordGeneratorDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ComposeDialogBehaviorTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
    }

    private fun launchHost(): ActivityController<DialogTestHostActivity> =
        Robolectric.buildActivity(DialogTestHostActivity::class.java).setup()

    @Test
    fun cancelableLoadingDialogDismissesOnScrimTap() {
        val controller = launchHost()
        try {
            val fragment = LoadingDialog().setCanCancel(true).setTitle("Loading")
            val dialog = controller.get().showDialogFragment(fragment)
            assertTrue(dialog.isShowing)
            dialog.tapScrim()
            assertFalse("Cancelable dialog should dismiss on scrim tap", dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cancelableLoadingDialogDismissesOnBackPress() {
        val controller = launchHost()
        try {
            val fragment = LoadingDialog().setCanCancel(true).setTitle("Loading")
            val dialog = controller.get().showDialogFragment(fragment)
            assertTrue(dialog.isShowing)
            dialog.pressBackAndIdle()
            assertFalse("Cancelable dialog should dismiss on back press", dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun nonCancelableLoadingDialogIgnoresScrimTapAndBackPress() {
        val controller = launchHost()
        try {
            var negativeCalls = 0
            val fragment =
                LoadingDialog()
                    .setCanCancel(false)
                    .setTitle("Loading")
                    .setNegativeButton("Cancel")
                    .setOnNegativeListener { negativeCalls++ }
            val dialog = controller.get().showDialogFragment(fragment)
            dialog.tapScrim()
            assertTrue("Non-cancelable dialog must ignore scrim taps", dialog.isShowing)
            dialog.pressBackAndIdle()
            assertTrue("Non-cancelable dialog must ignore back presses", dialog.isShowing)

            val cancel = dialog.semanticsNodes().clickableWithText("Cancel")
            assertTrue(cancel.click())
            idleMainAndCompose()
            assertEquals(1, negativeCalls)
            assertFalse(dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun click(node: SemanticsNode) {
        assertTrue(node.click())
        idleMainAndCompose()
    }

    @Test
    fun inputDialogPasswordSupportsClearVisibilityAndImeDone() {
        val controller = launchHost()
        try {
            val activity = controller.get()
            var resultTag: String? = null
            var resultInput: String? = null
            activity.inputPositiveCallback = { tag, input ->
                resultTag = tag
                resultInput = input
            }
            val dialog =
                activity.showDialogFragment(
                    InputDialog()
                        .setTitle("Password")
                        .setMessage("Enter the password")
                        .setHint("Password")
                        .setPositiveButton(R.string.ok)
                        .setNegativeButton(R.string.cancel)
                        .setTag("secret-tag")
                        .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
                )
            val field = dialog.semanticsNodes().first { it.config.contains(SemanticsProperties.EditableText) }
            assertEquals(ImeAction.Done, field.config[SemanticsProperties.ImeAction])

            dialog.setEditableText("s3cret")
            assertEquals("s3cret", dialog.editableTextValue())
            var nodes = dialog.semanticsNodes(merged = true)
            val clearDescription = activity.getString(R.string.text_clear_button)
            assertNotNull(nodes.firstOrNull { it.contentDescriptions().contains(clearDescription) })
            val showDescription = activity.getString(R.string.agent2_show_password)
            val hideDescription = activity.getString(R.string.agent2_hide_password)
            click(nodes.clickableWithDescription(showDescription))

            nodes = dialog.semanticsNodes(merged = true)
            assertNotNull(nodes.firstOrNull { it.contentDescriptions().contains(hideDescription) })
            click(nodes.clickableWithDescription(clearDescription))
            assertEquals("", dialog.editableTextValue())

            dialog.setEditableText("from-ime")
            val imeField = dialog.semanticsNodes().first { it.config.contains(SemanticsProperties.EditableText) }
            assertEquals(ImeAction.Done, imeField.config[SemanticsProperties.ImeAction])
            val imeAction =
                imeField.config[SemanticsActions.OnImeAction].action
                    ?: imeField.config[SemanticsActions.PerformImeAction].action
            assertNotNull("IME done action should be available", imeAction)
            assertTrue(imeAction!!.invoke())
            idleMainAndCompose()
            assertEquals("secret-tag", resultTag)
            assertEquals("from-ime", resultInput)
            assertFalse(dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun inputDialogRestoresEnteredTextAcrossRecreation() {
        val controller = launchHost()
        val tag = "input"
        try {
            val dialog =
                controller.get().showDialogFragment(
                    InputDialog()
                        .setTitle("Name")
                        .setHint("Name")
                        .setPositiveButton(R.string.ok)
                        .setNegativeButton(R.string.cancel),
                    tag,
                )
            dialog.setEditableText("restored value")
            controller.recreate()
            idleMainAndCompose()
            val restoredActivity = controller.get()
            val restoredFragment = restoredActivity.supportFragmentManager.findFragmentByTag(tag) as InputDialog
            assertNotSame(dialog, restoredFragment.dialog)
            assertEquals("restored value", checkNotNull(restoredFragment.dialog).editableTextValue())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sortDialogUpdatesSelectionAndRestoresAcrossRecreation() {
        val controller = launchHost()
        val tag = "sort"
        try {
            var result: Pair<Int, Int>? = null
            val activity = controller.get()
            activity.sortCallback = { by, order -> result = by to order }
            val dialog =
                activity.showDialogFragment(
                    SortDialog()
                        .setTitle(R.string.sort)
                        .setPositiveButton(R.string.ok)
                        .setNegativeButton(R.string.cancel)
                        .setSortOrder(SortDialog.MOD_TIME_DESCENDING),
                    tag,
                )
            val activityLabels = activityLabels(activity)
            var nodes = dialog.semanticsNodes(merged = true)
            assertTrue(nodes.any { it.hasText(activityLabels.sortBy) })
            assertTrue(nodes.any { it.hasText(activityLabels.sortOrder) })
            assertTrue(nodes.clickableWithText("By modification date").config[SemanticsProperties.Selected])
            assertTrue(nodes.clickableWithText("Descending").config[SemanticsProperties.Selected])

            click(nodes.clickableWithText("By size"))
            click(dialog.semanticsNodes().clickableWithText("Ascending"))
            nodes = dialog.semanticsNodes(merged = true)
            assertTrue(nodes.clickableWithText("By size").config[SemanticsProperties.Selected])
            assertTrue(nodes.clickableWithText("Ascending").config[SemanticsProperties.Selected])

            controller.recreate()
            idleMainAndCompose()
            val restoredActivity = controller.get()
            restoredActivity.sortCallback = { by, order -> result = by to order }
            val restoredFragment = restoredActivity.supportFragmentManager.findFragmentByTag(tag) as SortDialog
            val restoredDialog = checkNotNull(restoredFragment.dialog)
            restoredDialog.also { assertNotSame(dialog, it) }
            val restoredNodes = restoredDialog.semanticsNodes()
            assertTrue(restoredNodes.clickableWithText("By size").config[SemanticsProperties.Selected])
            assertTrue(restoredNodes.clickableWithText("Ascending").config[SemanticsProperties.Selected])

            click(restoredNodes.clickableWithText("OK"))
            assertEquals(R.id.radio_sort_size to R.id.radio_sort_ascending, result)
            assertFalse(restoredDialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private data class ActivityLabels(
        val sortBy: String,
        val sortOrder: String,
    )

    private fun activityLabels(activity: Activity): ActivityLabels =
        ActivityLabels(
            sortBy = activity.getString(R.string.wave8_dialog_sort_by),
            sortOrder = activity.getString(R.string.wave8_dialog_sort_order),
        )

    @Test
    fun passwordGeneratorDialogDisablesConfirmationUntilACharacterSetIsSelected() {
        val controller = launchHost()
        try {
            val activity = controller.get()
            val dialog = activity.showDialogFragment(PasswordGeneratorDialog(), "password")
            val labels =
                listOf(
                    activity.getString(R.string.password_lower_case_checkbox),
                    activity.getString(R.string.password_upper_case_checkbox),
                    activity.getString(R.string.password_numbers_checkbox),
                    activity.getString(R.string.password_special_chars_checkbox),
                )
            for (label in labels) {
                val row =
                    dialog.semanticsNodes(merged = true).first {
                        it.hasText(label) && it.config.contains(SemanticsProperties.ToggleableState)
                    }
                assertEquals(ToggleableState.On, row.config[SemanticsProperties.ToggleableState])
                click(row)
            }
            var nodes = dialog.semanticsNodes(merged = true)
            assertTrue(nodes.any { it.hasText(activity.getString(R.string.nothing_selected)) })
            val disabledConfirm = nodes.first { it.hasText(activity.getString(R.string.set_password_button)) }
            assertTrue(disabledConfirm.config.contains(SemanticsProperties.Disabled))

            val numbersLabel = activity.getString(R.string.password_numbers_checkbox)
            val numbersRow =
                dialog.semanticsNodes(merged = true).first {
                    it.hasText(numbersLabel) && it.config.contains(SemanticsProperties.ToggleableState)
                }
            click(numbersRow)
            nodes = dialog.semanticsNodes(merged = true)
            assertFalse(nodes.any { it.hasText(activity.getString(R.string.nothing_selected)) })
            val enabledConfirm = nodes.first { it.hasText(activity.getString(R.string.set_password_button)) }
            assertFalse(enabledConfirm.config.contains(SemanticsProperties.Disabled))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
