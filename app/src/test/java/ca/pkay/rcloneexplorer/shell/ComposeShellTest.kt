package ca.pkay.rcloneexplorer.shell

import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.View
import androidx.appcompat.view.menu.MenuBuilder
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComposeShellTest {
    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
    }

    private class FakeWindow(
        var titleValue: CharSequence? = "Remotes",
    ) : ExplorerChromeWindow {
        var lastNavigationIcon: ExplorerNavigationIcon? = null
        var drawerOpened = false

        override fun currentTitle(): CharSequence? = titleValue

        override fun setTitle(title: CharSequence) {
            titleValue = title
        }

        override fun setTitle(titleRes: Int) {
            titleValue = "res:$titleRes"
        }

        override fun setNavigationIcon(icon: ExplorerNavigationIcon) {
            lastNavigationIcon = icon
        }

        override fun openNavigationDrawer() {
            drawerOpened = true
        }
    }

    private class RecordingListener : ExplorerChromeListener {
        val events = mutableListOf<String>()
        val queries = mutableListOf<String>()
        var lastBreadcrumb: String? = null

        override fun onSearchButtonClicked() {
            events += "search"
        }

        override fun onSearchQueryChanged(query: String) {
            queries += query
            events += "query:$query"
        }

        override fun onSearchClearClicked() {
            events += "clear"
        }

        override fun onBreadcrumbClicked(path: String?) {
            lastBreadcrumb = path
            events += "crumb:$path"
        }
    }

    @Test
    fun chromeControllerTracksChromeStateForCompose() {
        val controller = ShellChromeController("Remotes")

        controller.updateTitle("drive")
        controller.setNavigationIcon(ExplorerNavigationIcon.CANCEL)
        controller.showSearch(requestFocus = true)
        controller.updateSearchQuery("report")
        controller.addBreadcrumb("drive", "//drive")
        controller.buildBreadcrumbsFromPath("/drive/folder")
        controller.removeLastBreadcrumb()
        controller.setActions(
            listOf(
                ShellActionItem(
                    itemId = R.id.action_sort,
                    title = "Sort",
                    iconRes = R.drawable.ic_sort,
                    primary = true,
                ),
            ),
        )

        val state = controller.state
        assertEquals("drive", state.title)
        assertEquals(ExplorerNavigationIcon.CANCEL, state.navigationIcon)
        assertTrue(state.searchVisible)
        assertEquals(1, state.searchFocusRequest)
        assertEquals("report", state.searchQuery)
        assertFalse(controller.isSearchQueryEmpty())
        assertEquals(listOf("drive"), state.breadcrumbs.map { it.title })
        assertEquals(R.id.action_sort, state.actions.single().itemId)

        controller.hideSearch()
        assertFalse(controller.state.searchVisible)
        assertTrue(controller.state.searchButtonVisible)
        controller.hideSearchButton()
        assertFalse(controller.state.searchButtonVisible)
        controller.clearBreadcrumbs()
        assertTrue(controller.state.breadcrumbs.isEmpty())
    }

    @Test
    fun chromeControllerDispatchesComposeSearchBreadcrumbActions() {
        val controller = ShellChromeController()
        val listener = RecordingListener()
        controller.listener = listener
        controller.addBreadcrumb("drive", "//drive")
        controller.addBreadcrumb("folder", "//drive/folder")

        controller.dispatchSearchButtonClick()
        controller.dispatchSearchQueryChanged("report")
        controller.dispatchSearchClearClick()
        controller.dispatchBreadcrumbClick("//drive")

        assertEquals(listOf("search", "query:report", "clear", "crumb://drive"), listener.events)
        assertEquals(listOf("report"), listener.queries)
        assertEquals(listOf("drive", "folder"), controller.state.breadcrumbs.map { it.title })
    }

    @Test
    fun drawerControllerTracksSelectionPermissionsAndPinnedRemotes() {
        val controller = ShellDrawerController()
        assertNull(controller.state.selectedItemId)
        assertFalse(controller.state.permissionsVisible)
        assertTrue(controller.state.pinnedRemotes.isEmpty())

        val remote = ShellDrawerRemoteItem(2, "drive", R.drawable.ic_twotone_cloud_24)
        controller.setSelectedItem(R.id.nav_tasks)
        controller.setPermissionsVisible(true)
        controller.setPinnedRemotes(listOf(remote))

        assertEquals(R.id.nav_tasks, controller.state.selectedItemId)
        assertTrue(controller.state.permissionsVisible)
        assertEquals(listOf(remote), controller.state.pinnedRemotes)

        controller.setSelectedItem(R.id.nav_remotes)
        controller.setPermissionsVisible(false)
        controller.setPinnedRemotes(emptyList())
        assertEquals(R.id.nav_remotes, controller.state.selectedItemId)
        assertFalse(controller.state.permissionsVisible)
        assertTrue(controller.state.pinnedRemotes.isEmpty())
    }

    @Test
    fun chromeControllerRestoresSearchAtomically() {
        val controller = ShellChromeController()

        controller.restoreSearch("report", requestFocus = false)

        assertTrue(controller.state.searchVisible)
        assertFalse(controller.state.searchButtonVisible)
        assertEquals("report", controller.state.searchQuery)
        assertEquals(0, controller.state.searchFocusRequest)
        assertFalse(controller.isSearchQueryEmpty())

        controller.restoreSearch("report", requestFocus = true)
        assertEquals(1, controller.state.searchFocusRequest)
        assertEquals("report", controller.state.searchQuery)
        assertTrue(controller.state.searchVisible)
    }

    @Test
    fun shellExplorerChromeRestoresSearchSilentlyInComposeState() {
        val controller = ShellChromeController()
        val chrome = ShellExplorerChrome(controller, FakeWindow())
        val listener = RecordingListener()
        chrome.bind(listener)

        chrome.restoreSearch("report", requestFocus = true)

        assertTrue(controller.state.searchVisible)
        assertFalse(controller.state.searchButtonVisible)
        assertEquals("report", controller.state.searchQuery)
        assertEquals(1, controller.state.searchFocusRequest)
        assertTrue(listener.queries.isEmpty())
        assertTrue(listener.events.isEmpty())

        chrome.onSearchClearClicked()
        assertEquals(listOf("clear"), listener.events)

        chrome.setSearchQuery("")
        assertTrue(controller.isSearchQueryEmpty())
        assertEquals("", controller.state.searchQuery)
        assertEquals(listOf(""), listener.queries)
    }

    @Test
    fun shellExplorerChromeSetSearchQuerySilentlyUpdatesStateWithoutNotifyingListener() {
        val controller = ShellChromeController()
        val chrome = ShellExplorerChrome(controller, FakeWindow())
        val listener = RecordingListener()
        chrome.bind(listener)

        chrome.setSearchQuerySilently("report")

        assertEquals("report", controller.state.searchQuery)
        assertTrue("Silent query update must not dispatch queries", listener.queries.isEmpty())
        assertTrue("Silent query update must not dispatch events", listener.events.isEmpty())
    }

    @Test
    fun shellExplorerChromeUpdatesWindowAndControllerAndNotifiesModeChanges() {
        val controller = ShellChromeController("Initial")
        val window = FakeWindow()
        var chromeChanges = 0
        val chrome =
            ShellExplorerChrome(
                controller = controller,
                window = window,
                titleResolver = { titleRes -> context.getString(titleRes) },
                onChromeChanged = { chromeChanges++ },
            )
        val listener = RecordingListener()
        chrome.bind(listener)

        chrome.setTitle("drive")
        assertEquals("drive", controller.state.title)
        assertEquals("drive", window.titleValue)

        chrome.setTitle(R.string.select_destination)
        assertEquals(context.getString(R.string.select_destination), controller.state.title)
        assertEquals("res:${R.string.select_destination}", window.titleValue)

        chrome.setNavigationIcon(ExplorerNavigationIcon.CANCEL)
        assertEquals(ExplorerNavigationIcon.CANCEL, controller.state.navigationIcon)
        assertEquals(ExplorerNavigationIcon.CANCEL, window.lastNavigationIcon)

        assertEquals(3, chromeChanges)
    }

    @Test
    fun shellExplorerChromeKeepsSearchAndBreadcrumbsInControllerOnce() {
        val controller = ShellChromeController()
        val chrome = ShellExplorerChrome(controller, FakeWindow())
        val listener = RecordingListener()
        chrome.bind(listener)

        chrome.setSearchButtonVisible(true)
        assertTrue(controller.state.searchButtonVisible)

        chrome.onSearchButtonClicked()
        assertEquals(listOf("search"), listener.events)

        chrome.showSearch(requestFocus = true)
        assertTrue(controller.state.searchVisible)
        assertFalse(controller.state.searchButtonVisible)
        assertEquals(1, controller.state.searchFocusRequest)

        chrome.onSearchQueryChanged("report")
        assertEquals("report", controller.state.searchQuery)
        assertEquals(listOf("report"), listener.queries)

        chrome.setSearchQuery("archive")
        assertEquals("archive", controller.state.searchQuery)
        assertEquals(listOf("report", "archive"), listener.queries)

        chrome.setSearchQuery("")
        assertEquals("", controller.state.searchQuery)
        assertTrue(controller.state.searchQuery.isEmpty())
        assertEquals(listOf("report", "archive", ""), listener.queries)

        chrome.hideSearch()
        assertFalse(controller.state.searchVisible)
        assertTrue(controller.state.searchButtonVisible)

        chrome.addBreadcrumb("drive", "//drive")
        chrome.addBreadcrumb("folder", "//drive/folder")
        chrome.onBreadcrumbClicked("//drive")
        assertEquals("//drive", listener.lastBreadcrumb)
        assertEquals(listOf("drive", "folder"), controller.state.breadcrumbs.map { it.title })
        assertEquals(listOf("//drive", "//drive/folder"), controller.state.breadcrumbs.map { it.path })
    }

    @Test
    fun shellMenuActionsMirrorVisibleToolbarItems() {
        val menu = MenuBuilder(context)
        menu.add(Menu.NONE, R.id.action_sort, Menu.NONE, R.string.sort)
        menu.add(Menu.NONE, R.id.action_select_all, Menu.NONE, R.string.select_all)
        menu.add(Menu.NONE, R.id.action_link, Menu.NONE, R.string.link).isVisible = false
        menu.add(Menu.NONE, R.id.action_serve, Menu.NONE, R.string.serve)
        val emptyTitle = menu.add(Menu.NONE, R.id.action_sync, Menu.NONE, "")
        emptyTitle.title = ""
        val subMenu = menu.addSubMenu("More")
        subMenu.add(Menu.NONE, R.id.action_go_to, Menu.NONE, R.string.go_to)

        val actions = ShellMenuActions.fromMenu(menu)

        assertEquals(
            listOf(R.id.action_sort, R.id.action_select_all, R.id.action_serve),
            actions.map { it.itemId },
        )
        assertTrue(actions[0].primary)
        assertEquals(R.drawable.ic_sort, actions[0].iconRes)
        assertFalse(actions[1].primary)
        assertEquals(R.drawable.ic_select_all, actions[1].iconRes)
        assertNull(actions[2].iconRes)
    }

    @Test
    fun activityMainLayoutKeepsComposeShellAndLegacyChromeContracts() {
        val root = View.inflate(context, R.layout.activity_main, null)

        val shellTopBar = root.findViewById<View>(R.id.shell_top_bar)
        val shellDrawer = root.findViewById<View>(R.id.shell_drawer)
        assertTrue(shellTopBar is ComposeView)
        assertEquals(View.VISIBLE, shellTopBar.visibility)
        assertTrue(shellDrawer is ComposeView)
        assertEquals(View.VISIBLE, shellDrawer.visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.legacy_shell_compat).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.nav_view).visibility)
        listOf(
            R.id.appBar,
            R.id.toolbar,
            R.id.flFragment,
        ).forEach { id ->
            val name = context.resources.getResourceEntryName(id)
            assertTrue("Expected hidden shell compat id $name", root.findViewById<View>(id) != null)
        }
        listOf(
            R.id.search_bar,
            R.id.search_field,
            R.id.search_clear,
            R.id.searchButton,
            R.id.breadcrumb_view,
        ).forEach { id ->
            val name = context.resources.getResourceEntryName(id)
            assertTrue(
                "Compose-owned $name must not be inflated as hidden XML",
                root.findViewById<View>(id) == null,
            )
        }

        val lockedConfig = root.findViewById<View>(R.id.locked_config)
        assertTrue("Locked config overlay should be a ComposeView", lockedConfig is ComposeView)
        assertEquals("Locked config overlay starts hidden", View.GONE, lockedConfig.visibility)
    }
}
