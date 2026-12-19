package ca.pkay.rcloneexplorer.ui.explorer

import android.view.Menu
import android.view.MenuItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerUiState

/** Owns the legacy folder options menu: capability visibility and action routing. */
@Suppress("TooManyFunctions")
internal class ExplorerOptionsMenuCoordinator(
    private val stateProvider: () -> ExplorerUiState,
    private val remoteProvider: () -> RemoteItem?,
    private val onEvent: (ExplorerEvent) -> Unit,
    private val openNavigationDrawer: () -> Unit,
) {
    private var menuSort: MenuItem? = null
    private var menuSelectAll: MenuItem? = null
    private var menuGoTo: MenuItem? = null
    private var menuLink: MenuItem? = null
    private var menuHttpServe: MenuItem? = null
    private var menuSync: MenuItem? = null
    private var menuEmptyTrash: MenuItem? = null

    fun bind(menu: Menu) {
        menuSort = menu.findItem(R.id.action_sort)
        menuSelectAll = menu.findItem(R.id.action_select_all)
        menuGoTo = menu.findItem(R.id.action_go_to)
        menuLink = menu.findItem(R.id.action_link)
        menuHttpServe = menu.findItem(R.id.action_serve)
        menuSync = menu.findItem(R.id.action_sync)
        menuEmptyTrash = menu.findItem(R.id.action_empty_trash)
    }

    fun updateVisibility(state: ExplorerUiState) {
        val remote = remoteProvider() ?: return
        val capabilities = ExplorerLogic.folderMenuCapabilities(remote, state.chromeMode)
        menuSort?.isVisible = capabilities.sortVisible
        menuSelectAll?.isVisible = capabilities.selectAllVisible
        menuGoTo?.isVisible = capabilities.goToVisible
        menuLink?.isVisible = capabilities.linkVisible
        menuHttpServe?.isVisible = capabilities.serveVisible
        menuSync?.isVisible = capabilities.syncVisible
        menuEmptyTrash?.isVisible = capabilities.emptyTrashVisible
    }

    fun onOptionsItemSelected(item: MenuItem): Boolean {
        val state = stateProvider()
        return when (item.itemId) {
            R.id.action_sort -> {
                onEvent(ExplorerEvent.SortDialogRequested)
                true
            }

            R.id.action_select_all -> {
                onEvent(ExplorerEvent.SelectAll)
                true
            }

            R.id.action_serve -> {
                onEvent(ExplorerEvent.ServeDialogRequested)
                true
            }

            R.id.action_empty_trash -> {
                onEvent(ExplorerEvent.EmptyTrashRequested)
                true
            }

            R.id.action_link -> {
                onEvent(ExplorerEvent.LinkRequested(state.currentPath))
                true
            }

            R.id.action_sync -> {
                onEvent(ExplorerEvent.SyncRequested(state.currentPath))
                true
            }

            R.id.action_go_to -> {
                onEvent(ExplorerEvent.GoToDialogRequested)
                true
            }

            android.R.id.home -> {
                when {
                    state.moveMode -> {
                        onEvent(ExplorerEvent.CancelMove)
                    }

                    state.selectedItems.isNotEmpty() -> {
                        onEvent(ExplorerEvent.CancelSelection)
                    }

                    else -> {
                        openNavigationDrawer()
                    }
                }
                true
            }

            else -> {
                false
            }
        }
    }
}
