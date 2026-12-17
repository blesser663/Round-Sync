package ca.pkay.rcloneexplorer.shell

import androidx.annotation.IdRes
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import ca.pkay.rcloneexplorer.Fragments.FileExplorerFragment
import ca.pkay.rcloneexplorer.Fragments.LogFragment
import ca.pkay.rcloneexplorer.Fragments.PermissionFragment
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Fragments.TasksFragment
import ca.pkay.rcloneexplorer.Fragments.TriggerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

/**
 * Owns shell fragment transactions, destination state and drawer selection so the activity only
 * adapts lifecycle and UI effects.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class ShellNavigationController(
    private val fragmentManager: FragmentManager,
    @IdRes private val containerId: Int,
    private val fileExplorerFragmentTag: String,
    private val onSelectDrawerItem: (Int) -> Unit,
    private val isFinishing: () -> Boolean,
    private val onReportShortcutUsage: (RemoteItem) -> Unit,
    private val onDestinationChanged: (ShellDestination?) -> Unit = {},
) {
    var fragment: Fragment? = null
        private set

    var shellState: ShellState = ShellState()
        private set

    fun updateState(state: ShellState) {
        if (shellState.currentDestination != state.currentDestination) {
            shellState = state
            onDestinationChanged(state.currentDestination)
        } else {
            shellState = state
        }
    }

    fun currentState(drawerOpen: Boolean): ShellState =
        shellState.copy(
            drawerOpen = drawerOpen,
            explorerBackStackEntryCount = fragmentManager.backStackEntryCount,
        )

    fun selectDrawerItem(menuItemId: Int) {
        onSelectDrawerItem(menuItemId)
    }

    fun clearCurrentFragment() {
        fragment = null
    }

    fun restoreExplorer(restoredFragment: FileExplorerFragment?) {
        if (restoredFragment == null) {
            startRemotesFragment()
            return
        }
        fragment = restoredFragment
        fragmentManager
            .beginTransaction()
            .replace(containerId, restoredFragment, fileExplorerFragmentTag)
            .commit()
        updateState(
            shellState.copy(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = 0,
            ),
        )
    }

    fun restoreRestoredTopLevelContent(destination: ShellDestination?): Boolean {
        val restoredFragment = fragmentManager.findFragmentById(containerId)
        if (destination == null || destination == ShellDestination.EXPLORER || restoredFragment == null) {
            return false
        }
        fragment = restoredFragment
        updateState(
            shellState.copy(
                currentDestination = destination,
                explorerBackStackEntryCount = 0,
            ),
        )
        return true
    }

    fun startDestination(destination: ShellDestination) {
        when (destination) {
            ShellDestination.REMOTES -> {
                startRemotesFragment()
            }

            ShellDestination.TASKS -> {
                startFragment(TasksFragment.newInstance(), ShellDestination.TASKS)
            }

            ShellDestination.TRIGGER -> {
                startFragment(TriggerFragment.newInstance(), ShellDestination.TRIGGER)
            }

            ShellDestination.LOGS -> {
                startFragment(LogFragment.newInstance(), ShellDestination.LOGS)
            }

            ShellDestination.PERMISSIONS -> {
                startFragment(PermissionFragment.newInstance(), ShellDestination.PERMISSIONS)
            }

            ShellDestination.EXPLORER -> {
                Unit
            }
        }
    }

    fun startRemotesFragment() {
        val remotesFragment = RemotesFragment.newInstance()
        fragment = remotesFragment
        popAllBackStackEntries()
        if (!isFinishing()) {
            fragmentManager
                .beginTransaction()
                .replace(containerId, remotesFragment)
                .commitAllowingStateLoss()
        }
        updateState(
            shellState.copy(
                currentDestination = ShellDestination.REMOTES,
                explorerBackStackEntryCount = 0,
            ),
        )
        selectDrawerItem(R.id.nav_remotes)
    }

    fun startRemote(
        remote: RemoteItem,
        addToBackStack: Boolean,
    ) {
        val explorerFragment = FileExplorerFragment.newInstance(remote)
        fragment = explorerFragment
        val transaction = fragmentManager.beginTransaction()
        transaction.replace(containerId, explorerFragment, fileExplorerFragmentTag)
        if (addToBackStack) {
            transaction.addToBackStack(null)
        }
        transaction.commit()
        updateState(
            shellState.copy(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = if (addToBackStack) 1 else 0,
            ),
        )
        onReportShortcutUsage(remote)
    }

    fun popAllBackStackEntries() {
        repeat(fragmentManager.backStackEntryCount) {
            fragmentManager.popBackStack()
        }
    }

    private fun startFragment(
        fragmentToStart: Fragment,
        destination: ShellDestination,
    ) {
        fragment = fragmentToStart
        popAllBackStackEntries()
        if (!isFinishing()) {
            fragmentManager
                .beginTransaction()
                .replace(containerId, fragmentToStart)
                .commitAllowingStateLoss()
        }
        updateState(
            shellState.copy(
                currentDestination = destination,
                explorerBackStackEntryCount = 0,
            ),
        )
    }
}
