package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.shell.ExplorerChrome
import ca.pkay.rcloneexplorer.shell.ExplorerChromeListener
import ca.pkay.rcloneexplorer.shell.ExplorerNavigationIcon

internal data class ExplorerChromeLabels(
    val selected: String,
    val selectDestination: String,
)

/** Pure title decision for the explorer chrome modes. */
internal fun explorerChromeTitle(
    state: ExplorerUiState,
    remoteTitle: String,
    labels: ExplorerChromeLabels,
): String =
    when (state.chromeMode) {
        ExplorerChromeMode.MOVE -> labels.selectDestination
        ExplorerChromeMode.SELECTION -> "${state.selectedItems.size} ${labels.selected}"
        ExplorerChromeMode.NORMAL -> remoteTitle
    }

/**
 * Coordinates shell-owned chrome calls (title, breadcrumbs, search and navigation
 * icon) from immutable explorer state while preserving the [ExplorerChrome] contract.
 */
@Suppress("TooManyFunctions")
internal class ExplorerChromeCoordinator(
    private val chrome: ExplorerChrome,
    private val remoteTitle: () -> String,
    private val labels: () -> ExplorerChromeLabels,
) {
    private var searchChromeShown = false
    private var lastRenderedTitle: String? = null
    private var lastNavigationIcon: ExplorerNavigationIcon? = null
    private var lastRenderedBreadcrumbs: List<ExplorerBreadcrumb>? = null
    private var suppressSearchQueryCallback = false

    fun resetView() {
        searchChromeShown = false
        lastRenderedTitle = null
        lastNavigationIcon = null
        lastRenderedBreadcrumbs = null
    }

    fun updateTitle(state: ExplorerUiState) {
        val title = explorerChromeTitle(state, remoteTitle(), labels())
        if (lastRenderedTitle == title) return
        chrome.setTitle(title)
        lastRenderedTitle = title
    }

    fun renderState(state: ExplorerUiState) {
        updateNavigationIcon(state.chromeMode)
        updateTitle(state)
        ensureSearchChrome(state)
        renderBreadcrumbs(state.breadcrumbs)
    }

    private fun updateNavigationIcon(mode: ExplorerChromeMode) {
        val navIcon =
            if (mode == ExplorerChromeMode.NORMAL) {
                ExplorerNavigationIcon.MENU
            } else {
                ExplorerNavigationIcon.CANCEL
            }
        if (lastNavigationIcon != navIcon) {
            chrome.setNavigationIcon(navIcon)
            lastNavigationIcon = navIcon
        }
    }

    private fun ensureSearchChrome(state: ExplorerUiState) {
        if (state.searchMode) {
            if (!searchChromeShown) {
                chrome.restoreSearch(state.searchString.orEmpty(), requestFocus = true)
                searchChromeShown = true
            }
        } else if (searchChromeShown) {
            chrome.hideSearch()
            searchChromeShown = false
        }
    }

    fun handleShowSearch() {
        if (!searchChromeShown) {
            chrome.showSearch(requestFocus = true)
            searchChromeShown = true
        }
    }

    fun handleHideSearch() {
        chrome.hideSearch()
        searchChromeShown = false
    }

    fun setSearchQuerySilently(query: String) {
        suppressSearchQueryCallback = true
        try {
            chrome.setSearchQuery(query)
        } finally {
            suppressSearchQueryCallback = false
        }
    }

    fun dispatchSearchQueryChanged(
        query: String,
        onChanged: (String) -> Unit,
    ) {
        if (suppressSearchQueryCallback) return
        onChanged(query)
    }

    fun renderBreadcrumbs(breadcrumbs: List<ExplorerBreadcrumb>) {
        if (lastRenderedBreadcrumbs == breadcrumbs) return
        chrome.clearBreadcrumbs()
        breadcrumbs.forEach { crumb -> chrome.addBreadcrumb(crumb.title, crumb.path) }
        lastRenderedBreadcrumbs = breadcrumbs
    }

    fun releaseChrome(
        listener: ExplorerChromeListener,
        originalToolbarTitle: String?,
    ) {
        if (chrome.unbind(listener)) {
            chrome.clearBreadcrumbs()
            chrome.setBreadcrumbsVisible(false)
            chrome.hideSearchBar()
            chrome.setTitle(originalToolbarTitle ?: "")
            chrome.setNavigationIcon(ExplorerNavigationIcon.MENU)
        }
    }
}
