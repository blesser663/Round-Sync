package ca.pkay.rcloneexplorer.ui

import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelProvider
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RoundSyncApplication
import ca.pkay.rcloneexplorer.TriggerEditorViewModel
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.contentDescriptions
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.hasText
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.semanticsNodes
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TriggerTimeDialogStateTest {
    private val application: RoundSyncApplication
        get() = RuntimeEnvironment.getApplication() as RoundSyncApplication
    private var controller: ActivityController<TriggerActivity>? = null

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
        Settings.System.putString(
            application.contentResolver,
            Settings.System.TIME_12_24,
            "12",
        )
    }

    @After
    fun tearDown() {
        runCatching { controller?.pause()?.stop()?.destroy() }
        controller = null
        ShadowDialog.reset()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launch(): ActivityController<TriggerActivity> {
        val intent =
            Intent(application, TriggerActivity::class.java).apply {
                putExtra(TriggerActivity.ID_EXTRA, 0L)
            }
        val next = Robolectric.buildActivity(TriggerActivity::class.java, intent)
        controller = next
        next.setup()
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("trigger editor did not load") {
            val activity = next.get()
            val viewModel = ViewModelProvider(activity)[TriggerEditorViewModel::class.java]
            !viewModel.state.value.loading &&
                contentComposeView(activity)
                    .semanticsNodes(merged = true)
                    .any { it.hasTimeLabelClickable(activity) }
        }
        return next
    }

    private fun contentComposeView(activity: TriggerActivity): ComposeView =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ComposeView

    private fun idleMainAndCompose() {
        val looper = shadowOf(Looper.getMainLooper())
        looper.idle()
        flushComposeTasks(24)
        looper.idle()
    }

    private fun waitFor(
        description: String,
        timeoutMillis: Long = 5_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            idleMainAndCompose()
            if (condition()) return
            if (System.nanoTime() >= deadline) break
            Thread.sleep(5)
        }
        assertTrue(description, condition())
    }

    private fun setDraftTitle(
        controller: ActivityController<TriggerActivity>,
        title: String,
    ) {
        val activity = controller.get()
        val field =
            contentComposeView(activity)
                .semanticsNodes()
                .firstOrNull { it.config.contains(SemanticsProperties.EditableText) }
        assertNotNull("Draft title field should be present", field)
        val setText = field!!.config[SemanticsActions.SetText].action
        assertNotNull("Draft title field should expose SetText", setText)
        assertTrue(setText!!.invoke(AnnotatedString(title)))
        idleMainAndCompose()
        val viewModel = ViewModelProvider(activity)[TriggerEditorViewModel::class.java]
        waitFor("draft title was not updated") { viewModel.state.value.title == title }
    }

    private fun openTimeDialog(activity: TriggerActivity): android.app.Dialog {
        val timeRow =
            contentComposeView(activity)
                .semanticsNodes(merged = true)
                .firstOrNull { it.hasTimeLabelClickable(activity) }
        assertNotNull("Time picker row should be clickable", timeRow)
        assertTrue("Time picker row click should be handled", timeRow!!.click())
        idleMainAndCompose()
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Time dialog should be shown", dialog)
        assertTrue("Time dialog should be showing", dialog.isShowing)
        return dialog
    }

    private fun recreateAndWaitForDialog(): android.app.Dialog {
        val current = checkNotNull(controller)
        ShadowDialog.reset()
        current.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("time dialog was not restored after recreation") {
            ShadowDialog.getLatestDialog()?.isShowing == true
        }
        return checkNotNull(ShadowDialog.getLatestDialog())
    }

    private fun SemanticsNode.hasTimeLabelClickable(activity: TriggerActivity): Boolean =
        hasText(activity.getString(R.string.trigger_time_label)) &&
            config.contains(SemanticsActions.OnClick)

    private fun dialogNodes(dialog: android.app.Dialog): List<SemanticsNode> {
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

    private fun timeField(
        nodes: List<SemanticsNode>,
        description: String,
    ): SemanticsNode =
        nodes.first { node ->
            node.config.contains(SemanticsProperties.EditableText) &&
                node.contentDescriptions().any { it.contains(description) }
        }

    private fun setTimeField(
        dialog: android.app.Dialog,
        description: String,
        value: String,
    ) {
        val field = timeField(dialogNodes(dialog), description)
        val action = checkNotNull(field.config[SemanticsActions.SetText].action) { "SetText action missing" }
        assertTrue(action.invoke(AnnotatedString(value)))
        idleMainAndCompose()
    }

    private fun clickableForText(
        nodes: List<SemanticsNode>,
        text: String,
    ): SemanticsNode {
        val label = nodes.first { it.hasText(text) }
        return nodes.first { node ->
            node.config.contains(SemanticsActions.OnClick) &&
                node.boundsInRoot.left <= label.boundsInRoot.left &&
                node.boundsInRoot.top <= label.boundsInRoot.top &&
                node.boundsInRoot.right >= label.boundsInRoot.right &&
                node.boundsInRoot.bottom >= label.boundsInRoot.bottom
        }
    }

    private fun assertDraftTitle(
        activity: TriggerActivity,
        expected: String,
    ) {
        val field =
            contentComposeView(activity)
                .semanticsNodes()
                .firstOrNull { it.config.contains(SemanticsProperties.EditableText) }
        assertNotNull("Draft title field should be present after recreation", field)
        assertEquals(expected, field!!.config[SemanticsProperties.EditableText].text)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp")
    fun compactTimeDialogRestoresUnconfirmedInputAndDraftAcrossRecreation() {
        val current = launch()
        setDraftTitle(current, "Nightly draft")
        val dialog = openTimeDialog(current.get())
        setTimeField(dialog, "for hour", "5")
        setTimeField(dialog, "for minutes", "30")

        val restoredDialog = recreateAndWaitForDialog()
        val restoredActivity = current.get()
        val restoredNodes = dialogNodes(restoredDialog)
        assertEquals(
            "5",
            timeField(restoredNodes, "for hour").config[SemanticsProperties.EditableText].text.trimStart('0'),
        )
        assertEquals(
            "30",
            timeField(restoredNodes, "for minutes").config[SemanticsProperties.EditableText].text,
        )
        assertDraftTitle(restoredActivity, "Nightly draft")

        assertTrue("Select action should be clickable", clickableForText(restoredNodes, "Select").click())
        idleMainAndCompose()
        val restoredViewModel = ViewModelProvider(restoredActivity)[TriggerEditorViewModel::class.java]
        waitFor("restored time selection was not applied") {
            restoredViewModel.state.value.time == 5 * 60 + 30
        }
        assertFalse("Time dialog should close after Select", restoredDialog.isShowing)
        assertDraftTitle(restoredActivity, "Nightly draft")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp")
    fun compactTimeDialogCancelDiscardsRestoredInputAndKeepsDraft() {
        val current = launch()
        setDraftTitle(current, "Nightly draft")
        val dialog = openTimeDialog(current.get())
        setTimeField(dialog, "for hour", "5")
        setTimeField(dialog, "for minutes", "30")

        val restoredDialog = recreateAndWaitForDialog()
        val restoredActivity = current.get()
        val restoredNodes = dialogNodes(restoredDialog)
        assertTrue("Cancel action should be clickable", clickableForText(restoredNodes, "Cancel").click())
        idleMainAndCompose()
        val restoredViewModel = ViewModelProvider(restoredActivity)[TriggerEditorViewModel::class.java]
        assertEquals("Cancel must not apply restored input", 0, restoredViewModel.state.value.time)
        assertFalse("Time dialog should close after Cancel", restoredDialog.isShowing)
        assertDraftTitle(restoredActivity, "Nightly draft")

        ShadowDialog.reset()
        current.recreate()
        idleMainAndCompose()
        assertEquals(
            "A closed time dialog must stay closed across recreation",
            null,
            ShadowDialog.getLatestDialog(),
        )
        val reopenedActivity = current.get()
        val reopenedDialog = openTimeDialog(reopenedActivity)
        val reopenedNodes = dialogNodes(reopenedDialog)
        assertEquals(
            "Reopened dialog should start from draft time, not cancelled input",
            "12",
            timeField(reopenedNodes, "for hour").config[SemanticsProperties.EditableText].text.trimStart('0'),
        )
        assertEquals(
            "00",
            timeField(reopenedNodes, "for minutes").config[SemanticsProperties.EditableText].text,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideTimeDialogRestoresDialSelectionAcrossRecreation() {
        val current = launch()
        setDraftTitle(current, "Nightly draft")
        val viewModel = ViewModelProvider(current.get())[TriggerEditorViewModel::class.java]
        viewModel.setTimeOfDay(1, 45)
        idleMainAndCompose()
        waitFor("draft time was not applied") { viewModel.state.value.time == 60 + 45 }

        val dialog = openTimeDialog(current.get())
        val nodes = dialogNodes(dialog)
        assertTrue("PM toggle should be clickable", clickableForText(nodes, "PM").click())
        idleMainAndCompose()

        val restoredDialog = recreateAndWaitForDialog()
        val restoredActivity = current.get()
        val restoredNodes = dialogNodes(restoredDialog)
        assertTrue("Select action should be clickable", clickableForText(restoredNodes, "Select").click())
        idleMainAndCompose()
        val restoredViewModel = ViewModelProvider(restoredActivity)[TriggerEditorViewModel::class.java]
        waitFor("restored dial selection should apply PM hour and preserved minutes") {
            restoredViewModel.state.value.time == 13 * 60 + 45
        }
        assertFalse("Time dialog should close after Select", restoredDialog.isShowing)
        assertDraftTitle(restoredActivity, "Nightly draft")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun timePickerStateSaverRestoresHourMinuteAnd24HourFlag() {
        val saver = TriggerTimePickerStateSaver
        val state = TimePickerState(18, 45, true)
        val scope =
            object : SaverScope {
                override fun canBeSaved(value: Any): Boolean = true
            }
        val saved = with(saver) { scope.save(state) }
        assertNotNull("Time picker state should be saveable", saved)
        val restored = saver.restore(checkNotNull(saved))
        assertNotNull("Time picker state should be restorable", restored)
        assertEquals(18, restored!!.hour)
        assertEquals(45, restored.minute)
        assertTrue("24-hour mode should be restored", restored.is24hour)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun wideTimeDialogCancelDiscardsRestoredDialSelection() {
        val current = launch()
        setDraftTitle(current, "Nightly draft")
        val viewModel = ViewModelProvider(current.get())[TriggerEditorViewModel::class.java]
        viewModel.setTimeOfDay(1, 0)
        idleMainAndCompose()
        waitFor("draft time was not applied") { viewModel.state.value.time == 60 }

        val dialog = openTimeDialog(current.get())
        val nodes = dialogNodes(dialog)
        assertTrue("PM toggle should be clickable", clickableForText(nodes, "PM").click())
        idleMainAndCompose()

        val restoredDialog = recreateAndWaitForDialog()
        val restoredActivity = current.get()
        val restoredNodes = dialogNodes(restoredDialog)
        assertTrue("Cancel action should be clickable", clickableForText(restoredNodes, "Cancel").click())
        idleMainAndCompose()
        val restoredViewModel = ViewModelProvider(restoredActivity)[TriggerEditorViewModel::class.java]
        assertEquals("Cancel must not apply restored dial selection", 60, restoredViewModel.state.value.time)
        assertFalse("Time dialog should close after Cancel", restoredDialog.isShowing)
        assertDraftTitle(restoredActivity, "Nightly draft")
    }
}
