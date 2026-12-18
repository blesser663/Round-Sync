package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h640dp")
class ExplorerActionBarTest {
    @Before
    fun setUp() {
        resetComposeMainDispatcher()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun launchHost(): ShellHostActivity = Robolectric.buildActivity(ShellHostActivity::class.java).setup().get()

    private fun pump() {
        shadowOf(Looper.getMainLooper()).idle()
        flushComposeTasks(12)
    }

    private fun state(
        initialized: Boolean = true,
        loading: Boolean = false,
        directoryError: ExplorerDirectoryError? = null,
    ) = ExplorerUiState(
        moveMode = true,
        initialized = initialized,
        loading = loading,
        directoryError = directoryError,
    )

    @Test
    fun selectionAndMoveUseOneBarAndDispatchEachActionOnce() {
        val activity = launchHost()
        val remote = RemoteItem("drive", "drive")
        val files =
            listOf("a.txt", "b.txt").map { name ->
                FileItem(remote, name, name, 10L, "2026-06-01T00:00:00Z", "text/plain", false, false)
            }
        var current by mutableStateOf(ExplorerUiState(selectedItems = files))
        val events = mutableListOf<ExplorerEvent>()
        activity.showContent {
            ExplorerTheme {
                ExplorerActionBar(current, onEvent = { events += it })
            }
        }
        pump()

        val view = activity.composeView
        assertNotNull(view.findTagged(R.id.bottom_bar))
        assertNull(view.findTagged(R.id.move_bar))
        assertTrue(view.findTagged(R.id.file_rename)!!.config.contains(SemanticsProperties.Disabled))

        current = current.copy(selectedItems = files.take(1))
        pump()
        assertFalse(view.findTagged(R.id.file_rename)!!.config.contains(SemanticsProperties.Disabled))
        listOf(R.id.file_download, R.id.file_rename, R.id.file_delete, R.id.file_move).forEach { id ->
            assertTrue(view.findTagged(id)!!.click())
        }

        current = current.copy(moveMode = true)
        pump()
        assertNull(view.findTagged(R.id.bottom_bar))
        assertNotNull(view.findTagged(R.id.move_bar))
        assertTrue(view.findTagged(R.id.new_folder)!!.click())

        current = ExplorerUiState()
        pump()
        assertNull(view.findTagged(R.id.bottom_bar))
        assertNull(view.findTagged(R.id.move_bar))
        assertEquals(
            listOf(
                ExplorerEvent.DownloadSelected,
                ExplorerEvent.RenameSelected,
                ExplorerEvent.DeleteSelected,
                ExplorerEvent.MoveSelected,
                ExplorerEvent.NewFolderDialogRequested,
            ),
            events,
        )
    }

    @Test
    fun failedDestinationDisablesConfirmUntilRetryLoadsThenConfirmsMove() {
        val activity = launchHost()
        var currentState by mutableStateOf(state(directoryError = ExplorerDirectoryError.GENERIC))
        val events = mutableListOf<ExplorerEvent>()
        activity.showContent {
            ExplorerTheme {
                ExplorerActionBar(
                    state = currentState,
                    onEvent = { events += it },
                )
            }
        }
        pump()

        val failedConfirm = activity.composeView.findTagged(R.id.select_move)
        assertNotNull("Move confirm button missing", failedConfirm)
        assertTrue(
            "Failed destination must report confirm as disabled",
            failedConfirm!!.config.contains(SemanticsProperties.Disabled),
        )
        assertTrue(events.none { it == ExplorerEvent.ConfirmMove })

        currentState = state(loading = true)
        pump()
        val retryingConfirm = activity.composeView.findTagged(R.id.select_move)
        assertTrue(
            "Retrying destination must keep confirm disabled until listing loads",
            retryingConfirm!!.config.contains(SemanticsProperties.Disabled),
        )
        assertTrue(events.none { it == ExplorerEvent.ConfirmMove })

        currentState = state()
        pump()
        val readyConfirm = activity.composeView.findTagged(R.id.select_move)
        assertNotNull("Move confirm button missing after retry", readyConfirm)
        assertFalse(readyConfirm!!.config.contains(SemanticsProperties.Disabled))
        assertTrue(readyConfirm.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.ConfirmMove), events)
    }

    @Test
    fun cancelRemainsAvailableForFailedDestination() {
        val activity = launchHost()
        val events = mutableListOf<ExplorerEvent>()
        activity.showContent {
            ExplorerTheme {
                ExplorerActionBar(
                    state = state(directoryError = ExplorerDirectoryError.GENERIC),
                    onEvent = { events += it },
                )
            }
        }
        pump()

        val cancel = activity.composeView.findTagged(R.id.cancel_move)
        assertNotNull("Move cancel button missing", cancel)
        assertTrue(cancel!!.click())
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.CancelMove), events)
    }
}
