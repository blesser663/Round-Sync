package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.animation.AnimationUtils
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
@Suppress("TooManyFunctions")
interface ExplorerChromeListener {
    fun onSearchButtonClicked()

    fun onSearchQueryChanged(query: String)

    fun onSearchClearClicked()

    fun onBreadcrumbClicked(path: String?)

    fun onDownloadClicked()

    fun onMoveClicked()

    fun onRenameClicked()

    fun onDeleteClicked()

    fun onMoveCancelClicked()

    fun onMoveConfirmClicked()

    fun onNewFolderClicked()
}

/**
 * Shell-owned explorer chrome. The explorer only calls this contract and never
 * resolves activity toolbar/breadcrumb/action-bar IDs itself.
 */
@Suppress("TooManyFunctions")
interface ExplorerChrome {
    fun bind(
        listener: ExplorerChromeListener,
        fragmentRoot: View? = null,
    )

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

    fun showSelectionBar()

    fun hideSelectionBar()

    fun setRenameEnabled(enabled: Boolean)

    fun setMoveConfirmEnabled(enabled: Boolean) = Unit

    fun showMoveBar()

    fun hideMoveBar()

    fun openNavigationDrawer()
}

/**
 * Legacy XML implementation of [ExplorerChrome]. Views are resolved from the
 * shell content root (toolbar/search/breadcrumb) and the explorer fragment root
 * (bottom/move bars) until the Compose shell owns those views.
 */
@Suppress("TooManyFunctions")
class XmlExplorerChrome(
    private val shellRootProvider: () -> View?,
    private val window: ExplorerChromeWindow,
) : ExplorerChrome {
    private companion object {
        val barIds =
            listOf(
                R.id.file_download,
                R.id.file_move,
                R.id.file_rename,
                R.id.file_delete,
                R.id.cancel_move,
                R.id.select_move,
                R.id.new_folder,
            )
    }

    private var listener: ExplorerChromeListener? = null
    private var fragmentRoot: View? = null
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

    private fun barView(id: Int): View? {
        val fragmentView = fragmentRoot
        if (fragmentView != null) {
            fragmentView.findViewById<View>(id)?.let { return it }
        }
        return shellRoot()?.findViewById(id)
    }

    override fun bind(
        listener: ExplorerChromeListener,
        fragmentRoot: View?,
    ) {
        val previousRoot = this.fragmentRoot
        if (previousRoot != null && previousRoot !== fragmentRoot) {
            clearBarListeners(previousRoot)
        }
        this.listener = listener
        this.fragmentRoot = fragmentRoot
        val root = shellRoot()
        if (root != null) {
            bindShellListeners(root)
        }
        val barRoot = fragmentRoot ?: root
        if (barRoot != null) {
            barRoot.findViewById<View>(R.id.file_download)?.setOnClickListener {
                this.listener?.onDownloadClicked()
            }
            barRoot.findViewById<View>(R.id.file_move)?.setOnClickListener {
                this.listener?.onMoveClicked()
            }
            barRoot.findViewById<View>(R.id.file_rename)?.setOnClickListener {
                this.listener?.onRenameClicked()
            }
            barRoot.findViewById<View>(R.id.file_delete)?.setOnClickListener {
                this.listener?.onDeleteClicked()
            }
            barRoot.findViewById<View>(R.id.cancel_move)?.setOnClickListener {
                this.listener?.onMoveCancelClicked()
            }
            barRoot.findViewById<View>(R.id.select_move)?.setOnClickListener {
                this.listener?.onMoveConfirmClicked()
            }
            barRoot.findViewById<View>(R.id.new_folder)?.setOnClickListener {
                this.listener?.onNewFolderClicked()
            }
        }
    }

    override fun unbind(listener: ExplorerChromeListener): Boolean {
        if (this.listener !== listener) {
            return false
        }
        this.listener = null
        fragmentRoot?.let(::clearBarListeners)
        fragmentRoot = null
        shellRoot()?.let(::clearShellListeners)
        return true
    }

    private fun clearBarListeners(root: View) {
        barIds.forEach { id -> root.findViewById<View>(id)?.setOnClickListener(null) }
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

    override fun showSelectionBar() {
        val bottomBar = barView(R.id.bottom_bar) ?: return
        if (bottomBar.visibility == View.VISIBLE) {
            return
        }
        bottomBar.visibility = View.VISIBLE
        bottomBar.startAnimation(AnimationUtils.loadAnimation(bottomBar.context, R.anim.fade_in_animation))
    }

    override fun hideSelectionBar() {
        val bottomBar = barView(R.id.bottom_bar) ?: return
        if (bottomBar.visibility != View.VISIBLE) {
            return
        }
        bottomBar.animation = AnimationUtils.loadAnimation(bottomBar.context, R.anim.fade_out_animation)
        bottomBar.visibility = View.GONE
    }

    override fun setRenameEnabled(enabled: Boolean) {
        val renameButton = barView(R.id.file_rename) ?: return
        renameButton.alpha = if (enabled) 1f else 0.5f
        renameButton.isClickable = enabled
    }

    override fun setMoveConfirmEnabled(enabled: Boolean) {
        val confirmButton = barView(R.id.select_move) ?: return
        confirmButton.alpha = if (enabled) 1f else 0.5f
        confirmButton.isClickable = enabled
        confirmButton.isEnabled = enabled
    }

    override fun showMoveBar() {
        barView(R.id.move_bar)?.visibility = View.VISIBLE
    }

    override fun hideMoveBar() {
        val moveBar = barView(R.id.move_bar) ?: return
        moveBar.animation = AnimationUtils.loadAnimation(moveBar.context, R.anim.fade_out_animation)
        moveBar.visibility = View.GONE
    }

    override fun openNavigationDrawer() = window.openNavigationDrawer()
}
