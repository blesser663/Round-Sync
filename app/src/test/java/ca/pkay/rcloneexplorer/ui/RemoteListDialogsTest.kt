package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteDeleteError
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListDialog
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTheme
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import ca.pkay.rcloneexplorer.shell.textValues
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class RemoteListDialogsTest {
    private val remote =
        RemoteListItem(
            name = "alpha",
            type = 0,
            typeReadable = "Local Disk",
            displayName = "Alpha Remote",
        )

    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        ShadowDialog.reset()
    }

    private fun launchDialog(state: RemoteListViewModel.UiState): ShellHostActivity =
        Robolectric
            .buildActivity(ShellHostActivity::class.java)
            .setup()
            .get()
            .also { activity ->
                activity.showContent {
                    RoundSyncTheme(darkTheme = false) {
                        RemoteListDialogHost(state = state, onEvent = {})
                    }
                }
                repeat(8) {
                    if (ShadowDialog.getLatestDialog() == null) {
                        flushComposeTasks(1)
                    }
                }
                shadowOf(Looper.getMainLooper()).idle()
            }

    private fun deleteDialogState(deleteError: RemoteDeleteError?) =
        RemoteListViewModel.UiState(
            loading = false,
            configFileCreated = true,
            remotes = listOf(remote),
            allRemotes = listOf(remote),
            dialog = RemoteListDialog.Delete(remote),
            deleteError = deleteError,
        )

    private fun dialogNodes(merged: Boolean = false): List<SemanticsNode> {
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("Delete dialog should be shown", dialog)
        val decor = requireNotNull(dialog.window).decorView
        val ownerView =
            findSemanticsOwnerView(decor)
                ?: error("Compose semantics owner view not found in dialog")
        val owner =
            ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView) as SemanticsOwner
        val root = if (merged) owner.rootSemanticsNode else owner.unmergedRootSemanticsNode

        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return flatten(root)
    }

    private fun dialogTexts(): List<String> = dialogNodes().flatMap { it.textValues() }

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
    fun deleteDialogRendersFailureMessageAndKeepsRemoteVisible() {
        launchDialog(deleteDialogState(RemoteDeleteError.Failed(remote.name, "delete failed")))
        shadowOf(Looper.getMainLooper()).idle()

        val texts = dialogTexts()
        assertTrue("Remote name should stay visible, was $texts", texts.any { it == remote.displayName })
        assertTrue("Failure message should be rendered, was $texts", texts.any { it.contains("delete failed") })
    }

    @Test
    fun deleteDialogRendersTaskIdsForTaskConflict() {
        launchDialog(
            deleteDialogState(
                RemoteDeleteError.ReferencedByTasks(remote.name, listOf(42L, 43L)),
            ),
        )
        shadowOf(Looper.getMainLooper()).idle()

        val texts = dialogTexts()
        assertTrue("Remote name should stay visible, was $texts", texts.any { it == remote.displayName })
        val errorText = texts.firstOrNull { it.contains("42") && it.contains("43") }
        assertNotNull("Task IDs should be rendered in the error, was $texts", errorText)
        assertTrue(
            "Task conflict text should mention tasks: $errorText",
            errorText!!.contains("task", ignoreCase = true),
        )
    }

    @Test
    fun deleteDialogDisablesActionsWhileDeleting() {
        val activity = launchDialog(deleteDialogState(null).copy(deleting = true))
        shadowOf(Looper.getMainLooper()).idle()

        val nodes = dialogNodes(merged = true)
        val deleteLabel = activity.getString(R.string.delete)
        val cancelLabel = activity.getString(R.string.cancel)
        val deleteNode =
            nodes.firstOrNull { node ->
                node.config.contains(SemanticsProperties.Text) &&
                    node.config[SemanticsProperties.Text].any { it.text == deleteLabel }
            }
        val cancelNode =
            nodes.firstOrNull { node ->
                node.config.contains(SemanticsProperties.Text) &&
                    node.config[SemanticsProperties.Text].any { it.text == cancelLabel }
            }
        assertNotNull("Delete action should be present", deleteNode)
        assertNotNull("Cancel action should be present", cancelNode)
        assertTrue(
            "Delete action should be disabled while deleting",
            deleteNode!!.config.contains(SemanticsProperties.Disabled) ||
                !deleteNode.config.contains(SemanticsActions.OnClick),
        )
        assertTrue(
            "Cancel action should be disabled while deleting",
            cancelNode!!.config.contains(SemanticsProperties.Disabled) ||
                !cancelNode.config.contains(SemanticsActions.OnClick),
        )
    }

    @Test
    fun deleteDialogDoesNotShowErrorForAnotherRemote() {
        launchDialog(deleteDialogState(RemoteDeleteError.Failed("bravo", "other failure")))
        shadowOf(Looper.getMainLooper()).idle()

        val texts = dialogTexts()
        assertTrue("Remote name should stay visible, was $texts", texts.any { it == remote.displayName })
        assertTrue("Unrelated error should not be rendered, was $texts", texts.none { it.contains("other failure") })
    }
}
