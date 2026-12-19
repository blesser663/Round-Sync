package ca.pkay.rcloneexplorer.shell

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
     * Updates the visible search query without dispatching a query-change callback.
     * The Compose shell updates state only; listeners are notified explicitly through
     * [setSearchQuery] when a user edit occurs.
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
