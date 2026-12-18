package ca.pkay.rcloneexplorer.ui

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.shell.ShellHostActivity
import ca.pkay.rcloneexplorer.shell.click
import ca.pkay.rcloneexplorer.shell.findTagged
import ca.pkay.rcloneexplorer.shell.flushComposeTasks
import ca.pkay.rcloneexplorer.shell.resetComposeMainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class ExplorerMoveBarTest {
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
    fun failedDestinationDisablesConfirmUntilRetryLoadsThenConfirmsMove() {
        val activity = launchHost()
        var currentState by mutableStateOf(state(directoryError = ExplorerDirectoryError.GENERIC))
        val events = mutableListOf<ExplorerEvent>()
        activity.showContent {
            ExplorerTheme {
                ExplorerMoveBar(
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
                ExplorerMoveBar(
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
