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
 * Coordinates shell-owned chrome calls (title, breadcrumbs, search, mode bars and navigation
 * icon) from immutable explorer state while preserving the [ExplorerChrome] contract.
 */
@Suppress("TooManyFunctions")
internal class ExplorerChromeCoordinator(
    private val chrome: ExplorerChrome,
    private val remoteTitle: () -> String,
    private val labels: () -> ExplorerChromeLabels,
) {
    private var lastChromeMode: ExplorerChromeMode? = null
    private var searchChromeShown = false
    private var lastRenderedTitle: String? = null
    private var lastNavigationIcon: ExplorerNavigationIcon? = null
    private var lastRenderedBreadcrumbs: List<ExplorerBreadcrumb>? = null
    private var suppressSearchQueryCallback = false

    fun resetView() {
        lastChromeMode = null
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
        updateChromeMode(state)
        updateTitle(state)
        ensureSearchChrome(state)
        renderBreadcrumbs(state.breadcrumbs)
    }

    private fun updateChromeMode(state: ExplorerUiState) {
        val mode = state.chromeMode
        val previous = lastChromeMode
        when (mode) {
            ExplorerChromeMode.NORMAL -> applyNormalChrome(previous)
            ExplorerChromeMode.SELECTION -> applySelectionChrome(previous, state)
            ExplorerChromeMode.MOVE -> applyMoveChrome(previous, state)
        }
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
        lastChromeMode = mode
    }

    private fun applyNormalChrome(previous: ExplorerChromeMode?) {
        if (previous == ExplorerChromeMode.NORMAL) return
        chrome.hideSelectionBar()
        chrome.hideMoveBar()
    }

    private fun applySelectionChrome(
        previous: ExplorerChromeMode?,
        state: ExplorerUiState,
    ) {
        if (previous != ExplorerChromeMode.SELECTION) {
            chrome.showSelectionBar()
            chrome.hideMoveBar()
        }
        chrome.setRenameEnabled(state.renameEnabled)
    }

    private fun applyMoveChrome(
        previous: ExplorerChromeMode?,
        state: ExplorerUiState,
    ) {
        if (previous != ExplorerChromeMode.MOVE) {
            chrome.hideSelectionBar()
            chrome.showMoveBar()
        }
        chrome.setMoveConfirmEnabled(state.moveConfirmEnabled)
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
