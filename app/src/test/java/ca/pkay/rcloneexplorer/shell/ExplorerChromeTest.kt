package ca.pkay.rcloneexplorer.shell

import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExplorerChromeTest {
    private class FakeWindow(
        var titleValue: CharSequence? = "Remotes",
    ) : ExplorerChromeWindow {
        var lastNavigationIcon: ExplorerNavigationIcon? = null
        var drawerOpened = false
        val titles = mutableListOf<CharSequence>()

        override fun currentTitle(): CharSequence? = titleValue

        override fun setTitle(title: CharSequence) {
            titleValue = title
            titles += title
        }

        override fun setTitle(titleRes: Int) {
            setTitle("res:$titleRes")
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
        }

        override fun onSearchClearClicked() {
            events += "clear"
        }

        override fun onBreadcrumbClicked(path: String?) {
            lastBreadcrumb = path
            events += "crumb:$path"
        }
    }

    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
    }
    private lateinit var controller: ShellChromeController
    private lateinit var window: FakeWindow
    private lateinit var chrome: ShellExplorerChrome
    private lateinit var listener: RecordingListener

    @Before
    fun setUp() {
        controller = ShellChromeController("Remotes")
        window = FakeWindow()
        chrome =
            ShellExplorerChrome(
                controller = controller,
                window = window,
                titleResolver = { titleRes -> context.getString(titleRes) },
            )
        listener = RecordingListener()
        chrome.bind(listener)
    }

    @Test
    fun titleAndNavigationAreForwardedToHostWindowAndComposeState() {
        assertEquals("Remotes", chrome.currentTitle())

        chrome.setTitle("drive")
        chrome.setTitle(R.string.select_destination)
        chrome.setNavigationIcon(ExplorerNavigationIcon.CANCEL)
        chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)
        chrome.openNavigationDrawer()

        assertEquals(context.getString(R.string.select_destination), controller.state.title)
        assertEquals("res:${R.string.select_destination}", window.titleValue)
        assertEquals(listOf<CharSequence>("drive", "res:${R.string.select_destination}"), window.titles)
        assertEquals(ExplorerNavigationIcon.MENU, window.lastNavigationIcon)
        assertEquals(ExplorerNavigationIcon.MENU, controller.state.navigationIcon)
        assertTrue(window.drawerOpened)
    }

    @Test
    fun searchChromePreservesVisibilityQueryAndCallbacks() {
        chrome.setSearchButtonVisible(true)
        assertTrue(controller.state.searchButtonVisible)
        chrome.onSearchButtonClicked()
        assertEquals(listOf("search"), listener.events)

        chrome.showSearch(requestFocus = true)
        assertTrue(controller.state.searchVisible)
        assertFalse(controller.state.searchButtonVisible)
        assertEquals(1, controller.state.searchFocusRequest)

        chrome.setSearchQuery("report")
        assertEquals("report", controller.state.searchQuery)
        assertFalse(chrome.isSearchQueryEmpty())
        assertEquals(listOf("report"), listener.queries)

        chrome.onSearchClearClicked()
        assertTrue(listener.events.contains("clear"))

        chrome.hideSearch()
        assertFalse(controller.state.searchVisible)
        assertTrue(controller.state.searchButtonVisible)
        assertEquals(1, controller.state.hideKeyboardRequest)

        chrome.setSearchQuery("")
        assertTrue(chrome.isSearchQueryEmpty())
        chrome.hideSearchButton()
        assertFalse(controller.state.searchButtonVisible)

        chrome.setSearchButtonVisible(true)
        chrome.hideSearchBar()
        assertFalse(controller.state.searchVisible)
        assertTrue(controller.state.searchButtonVisible)
        assertEquals(2, controller.state.hideKeyboardRequest)
    }

    @Test
    fun restoreSearchUpdatesStateSilentlyOnce() {
        chrome.restoreSearch("report", requestFocus = false)

        assertTrue(controller.state.searchVisible)
        assertFalse(controller.state.searchButtonVisible)
        assertEquals("report", controller.state.searchQuery)
        assertEquals(0, controller.state.searchFocusRequest)
        assertFalse(chrome.isSearchQueryEmpty())
        assertTrue(listener.queries.isEmpty())
        assertTrue(listener.events.isEmpty())
    }

    @Test
    fun breadcrumbChromeUpdatesControllerStateAndDispatchesClicks() {
        chrome.setBreadcrumbsVisible(true)
        assertTrue(controller.state.breadcrumbsVisible)
        chrome.addBreadcrumb("drive", "//drive")
        chrome.addBreadcrumb("folder", "//drive/folder")
        assertEquals(listOf("drive", "folder"), controller.state.breadcrumbs.map { it.title })
        assertEquals(listOf("//drive", "//drive/folder"), controller.state.breadcrumbs.map { it.path })

        chrome.onBreadcrumbClicked("//drive")
        assertEquals("//drive", listener.lastBreadcrumb)
        assertEquals(listOf("crumb://drive"), listener.events)
        chrome.removeBreadcrumbsUpTo("//drive")
        assertEquals(listOf("drive"), controller.state.breadcrumbs.map { it.title })

        chrome.addBreadcrumb("folder", "//drive/folder")
        chrome.removeLastBreadcrumb()
        assertEquals(1, controller.state.breadcrumbs.size)

        chrome.addBreadcrumb("folder", "//drive/folder")
        chrome.removeBreadcrumbsUpTo("//drive")
        assertEquals(1, controller.state.breadcrumbs.size)

        chrome.clearBreadcrumbs()
        assertTrue(controller.state.breadcrumbs.isEmpty())
        chrome.buildBreadcrumbsFromPath("//drive/folder")
        assertEquals(
            listOf("//drive/folder"),
            controller.state.breadcrumbs.map { it.path },
        )
        chrome.clearBreadcrumbs()
        assertTrue(controller.state.breadcrumbs.isEmpty())

        chrome.setBreadcrumbsVisible(false)
        assertFalse(controller.state.breadcrumbsVisible)
    }

    @Test
    fun repeatedBindRoutesCallbacksToLatestListenerOnly() {
        assertTrue(chrome.unbind(listener))
        val second = RecordingListener()
        chrome.bind(second)
        assertTrue(chrome.unbind(second))
        val third = RecordingListener()
        chrome.bind(third)

        chrome.setSearchQuery("abc")
        chrome.onSearchButtonClicked()

        assertEquals(listOf("abc"), third.queries)
        assertEquals(listOf("search"), third.events)
        assertTrue(listener.queries.isEmpty())
        assertTrue(listener.events.isEmpty())
        assertTrue(second.queries.isEmpty())
        assertTrue(second.events.isEmpty())
    }

    @Test
    fun detachedExplorerReceivesNoActivityOwnedChromeCallbacks() {
        assertTrue(chrome.unbind(listener))
        assertFalse(chrome.unbind(listener))

        chrome.onSearchButtonClicked()
        chrome.onSearchClearClicked()
        chrome.onSearchQueryChanged("stale")
        chrome.addBreadcrumb("drive", "//drive")
        chrome.removeBreadcrumbsUpTo("//drive")
        chrome.onBreadcrumbClicked("//drive")

        assertTrue(listener.events.isEmpty())
        assertTrue(listener.queries.isEmpty())
        assertNull(listener.lastBreadcrumb)
        assertEquals("stale", controller.state.searchQuery)
    }

    @Test
    fun unbindStopsOldListenerAndRebindRoutesToNewListener() {
        assertTrue(chrome.unbind(listener))
        chrome.onSearchButtonClicked()
        assertTrue(listener.events.isEmpty())

        val second = RecordingListener()
        chrome.bind(second)
        assertFalse(chrome.unbind(listener))
        chrome.onSearchButtonClicked()
        assertEquals(listOf("search"), second.events)
        assertTrue(listener.events.isEmpty())
        assertTrue(chrome.unbind(second))
    }
}
