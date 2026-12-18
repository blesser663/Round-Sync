package ca.pkay.rcloneexplorer.shell

/** Compose owns the visible shell. Keep its activity XML mirror in sync for compatibility. */
@Suppress("TooManyFunctions")
class ShellExplorerChrome(
    private val controller: ShellChromeController,
    private val legacy: ExplorerChrome,
    private val titleResolver: (Int) -> CharSequence? = { null },
    private val onChromeChanged: () -> Unit = {},
) : ExplorerChrome {
    override fun bind(listener: ExplorerChromeListener) {
        controller.listener = listener
        legacy.bind(listener)
    }

    override fun unbind(listener: ExplorerChromeListener): Boolean {
        val released = legacy.unbind(listener)
        if (released) {
            controller.listener = null
        }
        return released
    }

    override fun currentTitle(): CharSequence? = legacy.currentTitle()

    override fun setTitle(title: CharSequence) {
        controller.updateTitle(title)
        legacy.setTitle(title)
        onChromeChanged()
    }

    override fun setTitle(titleRes: Int) {
        titleResolver(titleRes)?.let(controller::updateTitle)
        legacy.setTitle(titleRes)
        onChromeChanged()
    }

    override fun setNavigationIcon(icon: ExplorerNavigationIcon) {
        controller.setNavigationIcon(icon)
        legacy.setNavigationIcon(icon)
        onChromeChanged()
    }

    override fun hideSearchButton() {
        controller.hideSearchButton()
        legacy.hideSearchButton()
    }

    override fun setSearchButtonVisible(visible: Boolean) {
        controller.setSearchButtonVisible(visible)
        legacy.setSearchButtonVisible(visible)
    }

    override fun showSearch(requestFocus: Boolean) {
        controller.showSearch(requestFocus)
        legacy.showSearch(false)
    }

    override fun restoreSearch(
        query: String,
        requestFocus: Boolean,
    ) {
        controller.restoreSearch(query, requestFocus)
        legacy.setSearchQuerySilently(query)
        legacy.showSearch(false)
    }

    override fun hideSearch() {
        controller.hideSearch()
        legacy.hideSearch()
    }

    override fun hideSearchBar() {
        controller.hideSearchBar()
        legacy.hideSearchBar()
    }

    override fun setSearchQuery(query: String) {
        controller.updateSearchQuery(query)
        legacy.setSearchQuerySilently(query)
        controller.listener?.onSearchQueryChanged(query)
    }

    override fun setSearchQuerySilently(query: String) {
        controller.updateSearchQuery(query)
        legacy.setSearchQuerySilently(query)
    }

    override fun isSearchQueryEmpty(): Boolean = controller.isSearchQueryEmpty()

    override fun hideSearchKeyboard() {
        controller.requestHideKeyboard()
        legacy.hideSearchKeyboard()
    }

    override fun addBreadcrumb(
        title: String,
        path: String,
    ) {
        controller.addBreadcrumb(title, path)
        legacy.addBreadcrumb(title, path)
    }

    override fun buildBreadcrumbsFromPath(path: String) {
        controller.buildBreadcrumbsFromPath(path)
        legacy.buildBreadcrumbsFromPath(path)
    }

    override fun clearBreadcrumbs() {
        controller.clearBreadcrumbs()
        legacy.clearBreadcrumbs()
    }

    override fun removeLastBreadcrumb() {
        controller.removeLastBreadcrumb()
        legacy.removeLastBreadcrumb()
    }

    override fun removeBreadcrumbsUpTo(path: String) {
        controller.removeBreadcrumbsUpTo(path)
        legacy.removeBreadcrumbsUpTo(path)
    }

    override fun setBreadcrumbsVisible(visible: Boolean) {
        controller.setBreadcrumbsVisible(visible)
        legacy.setBreadcrumbsVisible(visible)
    }

    override fun openNavigationDrawer() = legacy.openNavigationDrawer()

    fun onSearchButtonClicked() = controller.dispatchSearchButtonClick()

    fun onSearchClearClicked() = controller.dispatchSearchClearClick()

    fun onSearchQueryChanged(query: String) = setSearchQuery(query)

    fun onBreadcrumbClicked(path: String) {
        // The explorer owns navigation and calls removeBreadcrumbsUpTo once after handling the click.
        controller.listener?.onBreadcrumbClicked(path)
    }
}
