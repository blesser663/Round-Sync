package ca.pkay.rcloneexplorer.shell

import android.view.Menu
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.drawerlayout.widget.DrawerLayout
import ca.pkay.rcloneexplorer.R
import com.google.android.material.navigation.NavigationView

/**
 * Synchronizes the Compose shell controllers with the compatibility XML chrome that remains in
 * activity_main. The hidden views preserve stable resource-id selectors, AppCompat options menus
 * and legacy test/app automation contracts while the Compose shell owns the visible chrome.
 */
class ShellLegacyCompat(
    private val activity: AppCompatActivity,
) {
    val drawer: DrawerLayout by lazy { activity.findViewById(R.id.drawer_layout) }

    private val navigationView: NavigationView by lazy { activity.findViewById(R.id.nav_view) }

    private val toolbar: Toolbar by lazy { activity.findViewById(R.id.toolbar) }

    fun bindNavigationListener(listener: NavigationView.OnNavigationItemSelectedListener) {
        navigationView.setNavigationItemSelectedListener(listener)
    }

    fun setupToolbar() {
        activity.setSupportActionBar(toolbar)
        val actionBar = activity.supportActionBar
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true)
            actionBar.setHomeAsUpIndicator(R.drawable.ic_menu)
            actionBar.setHomeActionContentDescription(R.string.navigation_menu_content_description)
        }
    }

    fun optionsMenu(): Menu = toolbar.menu

    fun setCheckedItem(menuItemId: Int) {
        navigationView.setCheckedItem(menuItemId)
    }

    fun clearCheckedItem() {
        navigationView.checkedItem?.isChecked = false
    }

    fun setPermissionsVisible(visible: Boolean) {
        navigationView.menu.findItem(R.id.nav_permissions).isVisible = visible
    }

    fun clearPinnedMenu() {
        navigationView.menu.removeItem(PINNED_SUBMENU_ITEM_ID)
    }

    fun renderPinnedRemotes(remotes: List<ShellDrawerRemoteItem>) {
        val menu = navigationView.menu
        menu.removeItem(PINNED_SUBMENU_ITEM_ID)
        val subMenu =
            menu.addSubMenu(
                R.id.drawer_pinned_header,
                PINNED_SUBMENU_ITEM_ID,
                Menu.NONE,
                R.string.nav_drawer_pinned_header,
            )
        remotes.forEach { remote ->
            val menuItem = subMenu.add(R.id.nav_pinned, remote.menuItemId, Menu.NONE, remote.title)
            menuItem.isCheckable = true
            menuItem.setIcon(remote.iconRes)
        }
    }

    fun bindDrawerFooterActions(
        onAbout: () -> Unit,
        onSettings: () -> Unit,
    ) {
        activity.findViewById<View>(R.id.navAbout).setOnClickListener { onAbout() }
        activity.findViewById<View>(R.id.navSettings).setOnClickListener { onSettings() }
    }

    private companion object {
        const val PINNED_SUBMENU_ITEM_ID = 1
    }
}
