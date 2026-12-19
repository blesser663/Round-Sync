package ca.pkay.rcloneexplorer.shell

import android.graphics.Rect
import android.view.Menu
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import ca.pkay.rcloneexplorer.R
import com.google.android.material.navigation.NavigationView

/**
 * Synchronizes the Compose shell controllers with the compatibility XML toolbar and navigation
 * menu that remain in activity_main. The hidden views preserve AppCompat options-menu/navigation
 * state and accessibility isolation while the Compose shell owns the visible chrome, search and
 * breadcrumbs.
 */
@Suppress("TooManyFunctions")
class ShellLegacyCompat(
    private val activity: AppCompatActivity,
) {
    val drawer: DrawerLayout by lazy { activity.findViewById(R.id.drawer_layout) }

    private val navigationView: NavigationView by lazy { activity.findViewById(R.id.nav_view) }

    private val toolbar: Toolbar by lazy { activity.findViewById(R.id.toolbar) }

    // DrawerLayout keeps its first child (the shell content) on-screen beneath the modal drawer.
    private val shellContent: View by lazy { drawer.getChildAt(0) }

    // The locked-config overlay lives inside shellContent, so hide the covered chrome subtrees
    // individually instead of hiding their shared ancestor (which would also hide the overlay).
    private val shellChrome: View by lazy { activity.findViewById(R.id.shell_content) }

    private val legacyShellCompat: View by lazy { activity.findViewById(R.id.legacy_shell_compat) }

    private val composeDrawer: View by lazy { activity.findViewById(R.id.shell_drawer) }

    private var accessibilityBound = false
    private var drawerShowing = false
    private var lockedConfigVisible = false

    /**
     * Modal drawers visually cover the shell, but the underlying views remain in the accessibility
     * tree and are still matched/tapped by accessibility-based automation (Maestro/TalkBack).
     * UIAutomator requests not-important views by default, so `importantForAccessibility` alone
     * does not hide descendants from it. Expose a childless node provider on the covered subtree
     * instead, and hide the off-screen drawer while closed.
     *
     * The locked-config overlay applies the same isolation to the covered shell chrome and drawer
     * until it is hidden again.
     */
    fun bindDrawerAccessibility() {
        val hiddenShellProvider = hiddenProvider(shellContent)
        val hiddenDrawerProvider = hiddenProvider(composeDrawer)
        val hiddenChromeProvider = hiddenProvider(shellChrome)
        val hiddenLegacyProvider = hiddenProvider(legacyShellCompat)
        shellContent.setAccessibilityDelegate(
            object : View.AccessibilityDelegate() {
                override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider? =
                    if (drawerShowing) hiddenShellProvider else null
            },
        )
        composeDrawer.setAccessibilityDelegate(
            object : View.AccessibilityDelegate() {
                override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider? =
                    if (drawerShowing) null else hiddenDrawerProvider
            },
        )
        shellChrome.setAccessibilityDelegate(
            object : View.AccessibilityDelegate() {
                override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider? =
                    if (lockedConfigVisible) hiddenChromeProvider else null
            },
        )
        legacyShellCompat.setAccessibilityDelegate(
            object : View.AccessibilityDelegate() {
                override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider? =
                    if (lockedConfigVisible) hiddenLegacyProvider else null
            },
        )

        // DrawerLayout updates its children's importance after notifying listeners (and restores
        // an open drawer without notifying them), so re-sync after layout and close callbacks.
        drawer.addDrawerListener(
            object : DrawerLayout.DrawerListener {
                override fun onDrawerSlide(
                    drawerView: View,
                    slideOffset: Float,
                ) = syncDrawerAccessibility()

                override fun onDrawerOpened(drawerView: View) = scheduleDrawerAccessibilitySync()

                override fun onDrawerClosed(drawerView: View) = scheduleDrawerAccessibilitySync()

                override fun onDrawerStateChanged(newState: Int) = syncDrawerAccessibility()
            },
        )
        drawer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncDrawerAccessibility() }
        accessibilityBound = true
        scheduleDrawerAccessibilitySync()
    }

    fun setLockedConfigVisible(visible: Boolean) {
        lockedConfigVisible = visible
        if (accessibilityBound) scheduleDrawerAccessibilitySync()
    }

    private fun hiddenNode(host: View): AccessibilityNodeInfo =
        AccessibilityNodeInfo.obtain(host).apply {
            packageName = activity.packageName
            className = host.javaClass.name
            isVisibleToUser = false
            isEnabled = false
            isFocusable = false
            isClickable = false
            setBoundsInParent(Rect())
            setBoundsInScreen(Rect())
        }

    private fun hiddenProvider(host: View): AccessibilityNodeProvider =
        object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
                if (virtualViewId == AccessibilityNodeProvider.HOST_VIEW_ID) {
                    hiddenNode(host)
                } else {
                    null
                }
        }

    private fun syncDrawerAccessibility() {
        if (!accessibilityBound) return
        drawerShowing =
            !lockedConfigVisible &&
            (drawer.isDrawerOpen(GravityCompat.START) || drawer.isDrawerVisible(GravityCompat.START))
        shellContent.importantForAccessibility =
            when {
                lockedConfigVisible -> View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                drawerShowing -> View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                else -> View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        shellChrome.importantForAccessibility =
            if (lockedConfigVisible) {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        // The compatibility chrome is hidden in XML; keep its existing accessibility contract.
        legacyShellCompat.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        composeDrawer.importantForAccessibility =
            if (drawerShowing) {
                View.IMPORTANT_FOR_ACCESSIBILITY_YES
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
    }

    private fun scheduleDrawerAccessibilitySync() {
        syncDrawerAccessibility()
        drawer.post { syncDrawerAccessibility() }
    }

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
