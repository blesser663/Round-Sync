package ca.pkay.rcloneexplorer.shell

/** Activity-backed explorer chrome driven entirely by Compose shell state. */
@Suppress("TooManyFunctions")
class ShellExplorerChrome(
    private val controller: ShellChromeController,
    private val window: ExplorerChromeWindow,
    private val titleResolver: (Int) -> CharSequence? = { null },
    private val onChromeChanged: () -> Unit = {},
) : ExplorerChrome {
    override fun bind(listener: ExplorerChromeListener) {
        controller.listener = listener
    }

    override fun unbind(listener: ExplorerChromeListener): Boolean {
        if (controller.listener !== listener) {
            return false
        }
        controller.listener = null
        return true
    }

    override fun currentTitle(): CharSequence? = window.currentTitle()

    override fun setTitle(title: CharSequence) {
        controller.updateTitle(title)
        window.setTitle(title)
        onChromeChanged()
    }

    override fun setTitle(titleRes: Int) {
        titleResolver(titleRes)?.let(controller::updateTitle)
        window.setTitle(titleRes)
        onChromeChanged()
    }

    override fun setNavigationIcon(icon: ExplorerNavigationIcon) {
        controller.setNavigationIcon(icon)
        window.setNavigationIcon(icon)
        onChromeChanged()
    }

    override fun hideSearchButton() {
        controller.hideSearchButton()
    }

    override fun setSearchButtonVisible(visible: Boolean) {
        controller.setSearchButtonVisible(visible)
    }

    override fun showSearch(requestFocus: Boolean) {
        controller.showSearch(requestFocus)
    }

    override fun restoreSearch(
        query: String,
        requestFocus: Boolean,
    ) {
        controller.restoreSearch(query, requestFocus)
    }

    override fun hideSearch() {
        controller.hideSearch()
    }

    override fun hideSearchBar() {
        controller.hideSearchBar()
    }

    override fun setSearchQuery(query: String) {
        controller.dispatchSearchQueryChanged(query)
    }

    override fun setSearchQuerySilently(query: String) {
        controller.updateSearchQuery(query)
    }

    override fun isSearchQueryEmpty(): Boolean = controller.isSearchQueryEmpty()

    override fun hideSearchKeyboard() {
        controller.requestHideKeyboard()
    }

    override fun addBreadcrumb(
        title: String,
        path: String,
    ) {
        controller.addBreadcrumb(title, path)
    }

    override fun buildBreadcrumbsFromPath(path: String) {
        controller.buildBreadcrumbsFromPath(path)
    }

    override fun clearBreadcrumbs() {
        controller.clearBreadcrumbs()
    }

    override fun removeLastBreadcrumb() {
        controller.removeLastBreadcrumb()
    }

    override fun removeBreadcrumbsUpTo(path: String) {
        controller.removeBreadcrumbsUpTo(path)
    }

    override fun setBreadcrumbsVisible(visible: Boolean) {
        controller.setBreadcrumbsVisible(visible)
    }

    override fun openNavigationDrawer() = window.openNavigationDrawer()

    fun onSearchButtonClicked() = controller.dispatchSearchButtonClick()

    fun onSearchClearClicked() = controller.dispatchSearchClearClick()

    fun onSearchQueryChanged(query: String) = setSearchQuery(query)

    fun onBreadcrumbClicked(path: String) {
        // The explorer owns navigation and calls removeBreadcrumbsUpTo once after handling the click.
        controller.dispatchBreadcrumbClick(path)
    }
}
