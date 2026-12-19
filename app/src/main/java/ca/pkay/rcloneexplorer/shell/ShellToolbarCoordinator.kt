package ca.pkay.rcloneexplorer.shell

import android.view.Menu
import android.view.MenuItem

/**
 * Mirrors the AppCompat options menu into Compose actions and dispatches
 * Compose action selections back to the legacy menu item callback.
 */
internal class ShellToolbarCoordinator(
    private val menuProvider: () -> Menu?,
    private val onActionsChanged: (List<ShellActionItem>) -> Unit,
    private val onMenuItemSelected: (MenuItem) -> Boolean,
) {
    fun syncFromMenu(menu: Menu? = menuProvider()) {
        if (menu == null) return
        onActionsChanged(ShellMenuActions.fromMenu(menu))
    }

    fun dispatchAction(itemId: Int): Boolean {
        val item = menuProvider()?.findItem(itemId) ?: return false
        return onMenuItemSelected(item)
    }
}
