package ca.pkay.rcloneexplorer.shell

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.ui.BreadcrumbView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        override fun onDownloadClicked() {
            events += "download"
        }

        override fun onMoveClicked() {
            events += "move"
        }

        override fun onRenameClicked() {
            events += "rename"
        }

        override fun onDeleteClicked() {
            events += "delete"
        }

        override fun onMoveCancelClicked() {
            events += "move_cancel"
        }

        override fun onMoveConfirmClicked() {
            events += "move_confirm"
        }

        override fun onNewFolderClicked() {
            events += "new_folder"
        }
    }

    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
    }
    private lateinit var shellRoot: View
    private lateinit var fragmentRoot: View
    private lateinit var window: FakeWindow
    private lateinit var chrome: XmlExplorerChrome
    private lateinit var listener: RecordingListener

    @Before
    fun setUp() {
        shellRoot = View.inflate(context, R.layout.activity_main, null)
        fragmentRoot = legacyExplorerRoot(context)
        window = FakeWindow()
        chrome = XmlExplorerChrome({ shellRoot }, window)
        listener = RecordingListener()
        chrome.bind(listener, fragmentRoot)
    }

    @Test
    fun titleAndNavigationAreForwardedToHostWindow() {
        assertEquals("Remotes", chrome.currentTitle())

        chrome.setTitle("drive")
        chrome.setTitle(R.string.select_destination)
        chrome.setNavigationIcon(ExplorerNavigationIcon.CANCEL)
        chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)
        chrome.openNavigationDrawer()

        assertEquals("res:${R.string.select_destination}", window.titleValue)
        assertEquals(listOf<CharSequence>("drive", "res:${R.string.select_destination}"), window.titles)
        assertEquals(ExplorerNavigationIcon.MENU, window.lastNavigationIcon)
        assertTrue(window.drawerOpened)
    }

    @Test
    fun searchChromePreservesVisibilityQueryAndCallbacks() {
        val searchBar = shellRoot.findViewById<View>(R.id.search_bar)
        val searchButton = shellRoot.findViewById<View>(R.id.searchButton)
        val searchClear = shellRoot.findViewById<View>(R.id.search_clear)
        val searchField = shellRoot.findViewById<EditText>(R.id.search_field)

        chrome.setSearchButtonVisible(true)
        assertEquals(View.VISIBLE, searchButton.visibility)
        searchButton.performClick()
        assertEquals(listOf("search"), listener.events)

        chrome.showSearch(requestFocus = false)
        assertEquals(View.VISIBLE, searchBar.visibility)
        assertEquals(View.GONE, searchButton.visibility)

        chrome.setSearchQuery("report")
        assertEquals("report", searchField.text.toString())
        assertFalse(chrome.isSearchQueryEmpty())
        assertTrue(listener.queries.contains("report"))

        searchClear.performClick()
        assertTrue(listener.events.contains("clear"))

        chrome.hideSearch()
        assertEquals(View.GONE, searchBar.visibility)
        assertEquals(View.VISIBLE, searchButton.visibility)

        chrome.setSearchQuery("")
        assertTrue(chrome.isSearchQueryEmpty())
        chrome.hideSearchButton()
        assertEquals(View.GONE, searchButton.visibility)

        chrome.setSearchButtonVisible(true)
        chrome.hideSearchBar()
        assertEquals(View.GONE, searchBar.visibility)
    }

    @Test
    fun restoreSearchUpdatesLegacyFieldsSilentlyOnce() {
        val searchBar = shellRoot.findViewById<View>(R.id.search_bar)
        val searchButton = shellRoot.findViewById<View>(R.id.searchButton)
        val searchField = shellRoot.findViewById<EditText>(R.id.search_field)

        chrome.restoreSearch("report", requestFocus = false)

        assertEquals("report", searchField.text.toString())
        assertEquals(View.VISIBLE, searchBar.visibility)
        assertEquals(View.GONE, searchButton.visibility)
        assertFalse(chrome.isSearchQueryEmpty())
        assertTrue(listener.queries.isEmpty())
        assertTrue(listener.events.isEmpty())
    }

    @Test
    fun breadcrumbChromeUpdatesCrumbViewAndDispatchesClicks() {
        val breadcrumbs = shellRoot.findViewById<BreadcrumbView>(R.id.breadcrumb_view)
        val crumbHolder = breadcrumbs.findViewById<ViewGroup>(R.id.crumbHolder)

        chrome.setBreadcrumbsVisible(true)
        assertEquals(View.VISIBLE, breadcrumbs.visibility)
        chrome.addBreadcrumb("drive", "//drive")
        chrome.addBreadcrumb("folder", "//drive/folder")
        assertEquals(2, crumbHolder.childCount)

        crumbHolder.getChildAt(0).performClick()
        assertEquals("//drive", listener.lastBreadcrumb)
        assertEquals(1, crumbHolder.childCount)

        chrome.addBreadcrumb("folder", "//drive/folder")
        chrome.removeLastBreadcrumb()
        assertEquals(1, crumbHolder.childCount)

        chrome.addBreadcrumb("folder", "//drive/folder")
        chrome.removeBreadcrumbsUpTo("//drive")
        assertEquals(1, crumbHolder.childCount)

        chrome.buildBreadcrumbsFromPath("//drive/folder")
        assertTrue(crumbHolder.childCount >= 1)
        chrome.clearBreadcrumbs()
        assertEquals(0, crumbHolder.childCount)

        chrome.setBreadcrumbsVisible(false)
        assertEquals(View.GONE, breadcrumbs.visibility)
    }

    @Test
    fun selectionAndMoveBarsOwnVisibilityAndActions() {
        val bottomBar = fragmentRoot.findViewById<View>(R.id.bottom_bar)
        val moveBar = fragmentRoot.findViewById<View>(R.id.move_bar)
        val rename = fragmentRoot.findViewById<View>(R.id.file_rename)
        val selectMove = fragmentRoot.findViewById<View>(R.id.select_move)

        chrome.showSelectionBar()
        assertEquals(View.VISIBLE, bottomBar.visibility)
        chrome.setRenameEnabled(false)
        assertEquals(0.5f, rename.alpha)
        assertFalse(rename.isClickable)
        chrome.setRenameEnabled(true)
        assertEquals(1f, rename.alpha)
        assertTrue(rename.isClickable)
        chrome.hideSelectionBar()
        assertEquals(View.GONE, bottomBar.visibility)

        chrome.showMoveBar()
        assertEquals(View.VISIBLE, moveBar.visibility)
        chrome.setMoveConfirmEnabled(false)
        assertEquals(0.5f, selectMove.alpha)
        assertFalse(selectMove.isClickable)
        assertFalse(selectMove.isEnabled)
        chrome.setMoveConfirmEnabled(true)
        assertEquals(1f, selectMove.alpha)
        assertTrue(selectMove.isClickable)
        assertTrue(selectMove.isEnabled)
        chrome.hideMoveBar()
        assertEquals(View.GONE, moveBar.visibility)

        fragmentRoot.findViewById<View>(R.id.file_download).performClick()
        fragmentRoot.findViewById<View>(R.id.file_move).performClick()
        fragmentRoot.findViewById<View>(R.id.file_rename).performClick()
        fragmentRoot.findViewById<View>(R.id.file_delete).performClick()
        fragmentRoot.findViewById<View>(R.id.cancel_move).performClick()
        fragmentRoot.findViewById<View>(R.id.select_move).performClick()
        fragmentRoot.findViewById<View>(R.id.new_folder).performClick()

        assertEquals(
            listOf(
                "download",
                "move",
                "rename",
                "delete",
                "move_cancel",
                "move_confirm",
                "new_folder",
            ),
            listener.events,
        )
    }

    @Test
    fun repeatedBindDoesNotRegisterDuplicateSearchWatchers() {
        assertTrue(chrome.unbind(listener))
        val second = RecordingListener()
        chrome.bind(second, fragmentRoot)
        assertTrue(chrome.unbind(second))
        val third = RecordingListener()
        chrome.bind(third, fragmentRoot)

        chrome.setSearchQuery("abc")

        assertEquals(listOf("abc"), third.queries)
        assertTrue(listener.queries.isEmpty())
        assertTrue(second.queries.isEmpty())
    }

    @Test
    fun detachedExplorerReceivesNoActivityOwnedChromeCallbacks() {
        assertTrue(chrome.unbind(listener))
        assertFalse(chrome.unbind(listener))

        shellRoot.findViewById<View>(R.id.searchButton).performClick()
        shellRoot.findViewById<View>(R.id.search_clear).performClick()
        shellRoot.findViewById<EditText>(R.id.search_field).setText("stale")
        val holder = shellRoot.findViewById<ViewGroup>(R.id.crumbHolder)
        chrome.addBreadcrumb("drive", "//drive")
        holder.getChildAt(0)?.performClick()
        fragmentRoot.findViewById<View>(R.id.file_delete).performClick()

        assertTrue(listener.events.isEmpty())
        assertTrue(listener.queries.isEmpty())
    }

    @Test
    fun unbindStopsOldListenerAndRebindRoutesToNewListener() {
        val oldRoot = fragmentRoot
        chrome.unbind(listener)
        shellRoot.findViewById<View>(R.id.searchButton).performClick()
        oldRoot.findViewById<View>(R.id.file_delete).performClick()
        assertTrue(listener.events.isEmpty())

        val newRoot = legacyExplorerRoot(context)
        val second = RecordingListener()
        chrome.bind(second, newRoot)
        shellRoot.findViewById<View>(R.id.searchButton).performClick()
        newRoot.findViewById<View>(R.id.file_delete).performClick()
        oldRoot.findViewById<View>(R.id.file_delete).performClick()
        assertEquals(listOf("search", "delete"), second.events)
        assertTrue(listener.events.isEmpty())
    }
}
