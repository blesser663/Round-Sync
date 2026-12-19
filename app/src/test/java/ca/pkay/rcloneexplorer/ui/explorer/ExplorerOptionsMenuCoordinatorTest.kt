package ca.pkay.rcloneexplorer.ui.explorer

import android.view.ContextThemeWrapper
import android.view.Menu
import androidx.appcompat.view.menu.MenuBuilder
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.ExplorerChromeMode
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.fakes.RoboMenuItem

@RunWith(RobolectricTestRunner::class)
class ExplorerOptionsMenuCoordinatorTest {
    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(
            ApplicationProvider.getApplicationContext(),
            R.style.AppTheme,
        )
    }

    private fun menu(): Menu =
        MenuBuilder(context).apply {
            add(Menu.NONE, R.id.action_sort, Menu.NONE, R.string.sort)
            add(Menu.NONE, R.id.action_select_all, Menu.NONE, R.string.select_all)
            add(Menu.NONE, R.id.action_go_to, Menu.NONE, R.string.go_to)
            add(Menu.NONE, R.id.action_link, Menu.NONE, R.string.link)
            add(Menu.NONE, R.id.action_serve, Menu.NONE, R.string.serve)
            add(Menu.NONE, R.id.action_sync, Menu.NONE, R.string.sync)
            add(Menu.NONE, R.id.action_empty_trash, Menu.NONE, R.string.empty_trash)
        }

    private class Harness(
        remote: RemoteItem?,
    ) {
        var remote: RemoteItem? = remote
        var state = ExplorerUiState()
        val events = mutableListOf<ExplorerEvent>()
        var drawerOpened = false

        fun coordinator() =
            ExplorerOptionsMenuCoordinator(
                stateProvider = { state },
                remoteProvider = { remote },
                onEvent = { events += it },
                openNavigationDrawer = { drawerOpened = true },
            )
    }

    @Test
    fun visibilityFollowsRemoteCapabilitiesAndChromeMode() {
        val harness = Harness(RemoteItem("drive", "drive"))
        val coordinator = harness.coordinator()
        val menu = menu()
        coordinator.bind(menu)

        coordinator.updateVisibility(ExplorerUiState(currentPath = "//drive"))
        assertTrue(menu.findItem(R.id.action_sort).isVisible)
        assertTrue(menu.findItem(R.id.action_select_all).isVisible)
        assertFalse(menu.findItem(R.id.action_go_to).isVisible)
        assertTrue(menu.findItem(R.id.action_link).isVisible)
        assertTrue(menu.findItem(R.id.action_serve).isVisible)
        assertTrue(menu.findItem(R.id.action_sync).isVisible)
        assertTrue(menu.findItem(R.id.action_empty_trash).isVisible)

        coordinator.updateVisibility(ExplorerUiState(chromeMode = ExplorerChromeMode.MOVE))
        assertTrue(menu.findItem(R.id.action_sort).isVisible)
        assertFalse(menu.findItem(R.id.action_select_all).isVisible)
        assertFalse(menu.findItem(R.id.action_go_to).isVisible)
        assertFalse(menu.findItem(R.id.action_link).isVisible)
        assertFalse(menu.findItem(R.id.action_serve).isVisible)
        assertFalse(menu.findItem(R.id.action_empty_trash).isVisible)

        harness.remote = RemoteItem("sftp", "sftp")
        coordinator.updateVisibility(ExplorerUiState())
        assertTrue(menu.findItem(R.id.action_go_to).isVisible)
        assertFalse(menu.findItem(R.id.action_empty_trash).isVisible)

        harness.remote = RemoteItem("local", "local")
        coordinator.updateVisibility(ExplorerUiState())
        assertFalse(menu.findItem(R.id.action_go_to).isVisible)
        assertFalse(menu.findItem(R.id.action_link).isVisible)
        assertFalse(menu.findItem(R.id.action_sync).isVisible)
    }

    @Test
    fun missingRemoteLeavesBoundMenuUntouched() {
        val harness = Harness(null)
        val coordinator = harness.coordinator()
        val menu = menu()
        coordinator.bind(menu)

        coordinator.updateVisibility(ExplorerUiState())

        assertTrue(menu.findItem(R.id.action_sort).isVisible)
        assertTrue(menu.findItem(R.id.action_link).isVisible)
    }

    @Test
    fun menuActionsEmitExpectedEventsUsingCurrentPath() {
        val harness = Harness(RemoteItem("drive", "drive"))
        harness.state = ExplorerUiState(currentPath = "//drive/folder")
        val coordinator = harness.coordinator()
        val expected =
            mapOf(
                R.id.action_sort to ExplorerEvent.SortDialogRequested,
                R.id.action_select_all to ExplorerEvent.SelectAll,
                R.id.action_serve to ExplorerEvent.ServeDialogRequested,
                R.id.action_empty_trash to ExplorerEvent.EmptyTrashRequested,
                R.id.action_link to ExplorerEvent.LinkRequested("//drive/folder"),
                R.id.action_sync to ExplorerEvent.SyncRequested("//drive/folder"),
                R.id.action_go_to to ExplorerEvent.GoToDialogRequested,
            )
        for ((id, event) in expected) {
            assertTrue(coordinator.onOptionsItemSelected(RoboMenuItem(id)))
            assertEquals(event, harness.events.last())
        }
        assertEquals(expected.size, harness.events.size)
        assertFalse(harness.drawerOpened)
    }

    @Test
    fun homeCancelsMoveSelectionOrOpensDrawer() {
        val harness = Harness(RemoteItem("drive", "drive"))
        val coordinator = harness.coordinator()

        harness.state = ExplorerUiState(moveMode = true)
        assertTrue(coordinator.onOptionsItemSelected(RoboMenuItem(android.R.id.home)))
        assertEquals(listOf<ExplorerEvent>(ExplorerEvent.CancelMove), harness.events)

        harness.state =
            ExplorerUiState(
                selectedItems =
                    listOf(
                        ca.pkay.rcloneexplorer.Items.FileItem(
                            harness.remote!!,
                            "//drive/a",
                            "a",
                            1,
                            "2026-06-01T00:00:00Z",
                            "text/plain",
                            false,
                            false,
                        ),
                    ),
            )
        assertTrue(coordinator.onOptionsItemSelected(RoboMenuItem(android.R.id.home)))
        assertEquals(ExplorerEvent.CancelSelection, harness.events.last())

        harness.state = ExplorerUiState()
        assertTrue(coordinator.onOptionsItemSelected(RoboMenuItem(android.R.id.home)))
        assertTrue(harness.drawerOpened)
        assertEquals(2, harness.events.size)
    }

    @Test
    fun unknownMenuItemIsNotHandled() {
        val harness = Harness(RemoteItem("drive", "drive"))
        assertFalse(harness.coordinator().onOptionsItemSelected(RoboMenuItem(-100)))
        assertTrue(harness.events.isEmpty())
    }
}
