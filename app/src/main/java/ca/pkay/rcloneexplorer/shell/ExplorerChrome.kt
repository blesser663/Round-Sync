package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import ca.pkay.rcloneexplorer.R
import de.felixnuesse.ui.BreadcrumbView

/** Navigation icon displayed by the explorer chrome. */
enum class ExplorerNavigationIcon {
    MENU,
    CANCEL,
}

/** Activity title/navigation adapter so the chrome does not depend on ActionBar APIs. */
interface ExplorerChromeWindow {
    fun currentTitle(): CharSequence?

    fun setTitle(title: CharSequence)

    fun setTitle(titleRes: Int)

    fun setNavigationIcon(icon: ExplorerNavigationIcon)

    fun openNavigationDrawer()
}

/** Callbacks dispatched from shell chrome views to the active explorer. */
interface ExplorerChromeListener {
    fun onSearchButtonClicked()

    fun onSearchQueryChanged(query: String)

    fun onSearchClearClicked()

    fun onBreadcrumbClicked(path: String?)
}

/**
 * Shell-owned explorer chrome. The explorer only calls this contract and never
 * resolves activity toolbar/breadcrumb/action-bar IDs itself.
 */
@Suppress("TooManyFunctions")
interface ExplorerChrome {
    fun bind(listener: ExplorerChromeListener)

    /** Releases [listener] if it still owns the chrome, returning whether it was released. */
    fun unbind(listener: ExplorerChromeListener): Boolean

    fun currentTitle(): CharSequence?

    fun setTitle(title: CharSequence)

    fun setTitle(titleRes: Int)

    fun setNavigationIcon(icon: ExplorerNavigationIcon)

    fun hideSearchButton()

    fun setSearchButtonVisible(visible: Boolean)

    fun showSearch(requestFocus: Boolean)

    /**
     * Restores search mode with [query] visible in one step without dispatching a
     * query-change callback; the explorer already holds the restored search string.
     */
    fun restoreSearch(
        query: String,
        requestFocus: Boolean,
    ) {
        setSearchQuerySilently(query)
        showSearch(requestFocus)
    }

    fun hideSearch()

    fun hideSearchBar()

    fun setSearchQuery(query: String)

    /**
     * Mirrors [query] into the legacy field without re-dispatching a text watcher event.
     * The Compose shell notifies listeners explicitly so both surfaces stay in sync once.
     */
    fun setSearchQuerySilently(query: String) {
        setSearchQuery(query)
    }

    fun isSearchQueryEmpty(): Boolean

    fun hideSearchKeyboard()

    fun addBreadcrumb(
        title: String,
        path: String,
    )

    fun buildBreadcrumbsFromPath(path: String)

    fun clearBreadcrumbs()

    fun removeLastBreadcrumb()

    fun removeBreadcrumbsUpTo(path: String)

    fun setBreadcrumbsVisible(visible: Boolean)

    fun openNavigationDrawer()
}

/** Mirrors activity title, navigation, search and breadcrumbs for the legacy shell. */
@Suppress("TooManyFunctions")
class XmlExplorerChrome(
    private val shellRootProvider: () -> View?,
    private val window: ExplorerChromeWindow,
) : ExplorerChrome {
    private var listener: ExplorerChromeListener? = null
    private var watcherField: EditText? = null
    private var suppressSearchWatcher = false

    private val searchWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int,
            ) {
                if (!suppressSearchWatcher) {
                    listener?.onSearchQueryChanged(s?.toString().orEmpty())
                }
            }

            override fun afterTextChanged(s: Editable?) = Unit
        }

    private val breadcrumbClickListener =
        object : BreadcrumbView.OnClickListener {
            override fun onBreadCrumbClicked(path: String?) {
                listener?.onBreadcrumbClicked(path)
            }
        }

    private fun shellRoot(): View? = shellRootProvider()

    private fun bindShellListeners(root: View) {
        root.findViewById<View>(R.id.searchButton)?.setOnClickListener {
            listener?.onSearchButtonClicked()
        }
        root.findViewById<View>(R.id.search_clear)?.setOnClickListener {
            listener?.onSearchClearClicked()
        }
        root.findViewById<BreadcrumbView>(R.id.breadcrumb_view)?.setOnClickListener(
            breadcrumbClickListener,
        )
        val field = root.findViewById<EditText>(R.id.search_field)
        if (field != null) {
            watcherField?.takeIf { it !== field }?.removeTextChangedListener(searchWatcher)
            field.removeTextChangedListener(searchWatcher)
            field.addTextChangedListener(searchWatcher)
            watcherField = field
        }
    }

    private fun clearShellListeners(root: View) {
        root.findViewById<View>(R.id.searchButton)?.setOnClickListener(null)
        root.findViewById<View>(R.id.search_clear)?.setOnClickListener(null)
        root.findViewById<BreadcrumbView>(R.id.breadcrumb_view)?.setOnClickListener(
            null as BreadcrumbView.OnClickListener?,
        )
        watcherField?.removeTextChangedListener(searchWatcher)
        watcherField = null
    }

    private fun searchBar(): View? = shellRoot()?.findViewById(R.id.search_bar)

    private fun searchButton(): View? = shellRoot()?.findViewById(R.id.searchButton)

    private fun searchField(): EditText? = shellRoot()?.findViewById(R.id.search_field)

    private fun breadcrumbView(): BreadcrumbView? = shellRoot()?.findViewById(R.id.breadcrumb_view)

    override fun bind(listener: ExplorerChromeListener) {
        this.listener = listener
        shellRoot()?.let(::bindShellListeners)
    }

    override fun unbind(listener: ExplorerChromeListener): Boolean {
        if (this.listener !== listener) {
            return false
        }
        this.listener = null
        shellRoot()?.let(::clearShellListeners)
        return true
    }

    override fun currentTitle(): CharSequence? = window.currentTitle()

    override fun setTitle(title: CharSequence) = window.setTitle(title)

    override fun setTitle(titleRes: Int) = window.setTitle(titleRes)

    override fun setNavigationIcon(icon: ExplorerNavigationIcon) = window.setNavigationIcon(icon)

    override fun hideSearchButton() {
        searchButton()?.visibility = View.GONE
    }

    override fun setSearchButtonVisible(visible: Boolean) {
        searchButton()?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun showSearch(requestFocus: Boolean) {
        searchBar()?.visibility = View.VISIBLE
        searchButton()?.visibility = View.GONE
        if (requestFocus) {
            val field = searchField() ?: return
            field.requestFocus()
            val keyboard =
                field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun restoreSearch(
        query: String,
        requestFocus: Boolean,
    ) {
        setSearchQuerySilently(query)
        showSearch(requestFocus)
    }

    override fun hideSearch() {
        searchBar()?.visibility = View.INVISIBLE
        searchButton()?.visibility = View.VISIBLE
    }

    override fun hideSearchBar() {
        searchBar()?.visibility = View.INVISIBLE
    }

    override fun setSearchQuery(query: String) {
        searchField()?.setText(query)
    }

    override fun setSearchQuerySilently(query: String) {
        val field = searchField() ?: return
        suppressSearchWatcher = true
        try {
            field.setText(query)
        } finally {
            suppressSearchWatcher = false
        }
    }

    override fun isSearchQueryEmpty(): Boolean = searchField()?.text?.toString().isNullOrEmpty()

    override fun hideSearchKeyboard() {
        val field = searchField() ?: return
        val keyboard =
            field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(field.windowToken, InputMethodManager.HIDE_IMPLICIT_ONLY)
    }

    override fun addBreadcrumb(
        title: String,
        path: String,
    ) {
        breadcrumbView()?.addCrumb(title, path)
    }

    override fun buildBreadcrumbsFromPath(path: String) {
        breadcrumbView()?.buildBreadCrumbsFromPath(path)
    }

    override fun clearBreadcrumbs() {
        breadcrumbView()?.clearCrumbs()
    }

    override fun removeLastBreadcrumb() {
        breadcrumbView()?.removeLastCrumb()
    }

    override fun removeBreadcrumbsUpTo(path: String) {
        breadcrumbView()?.removeCrumbsUpTo(path)
    }

    override fun setBreadcrumbsVisible(visible: Boolean) {
        breadcrumbView()?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun openNavigationDrawer() = window.openNavigationDrawer()
}
