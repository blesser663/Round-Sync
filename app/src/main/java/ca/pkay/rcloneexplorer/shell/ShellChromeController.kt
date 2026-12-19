package ca.pkay.rcloneexplorer.shell

import android.view.Menu
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ca.pkay.rcloneexplorer.R

/** A fragment-provided options action mirrored from the legacy toolbar menu. */
data class ShellActionItem(
    val itemId: Int,
    val title: String,
    val iconRes: Int? = null,
    val primary: Boolean = false,
)

/** Callbacks dispatched by the Compose shell top bar. */
class ShellTopBarCallbacks(
    val onNavigationClick: () -> Unit,
    val onSearchButtonClick: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onSearchClearClick: () -> Unit,
    val onBreadcrumbClick: (String) -> Unit,
    val onActionSelected: (Int) -> Unit,
)

/** Maps the legacy toolbar options menu into Compose top bar actions. */
object ShellMenuActions {
    fun fromMenu(menu: Menu): List<ShellActionItem> =
        (0 until menu.size()).mapNotNull { index ->
            val item = menu.getItem(index)
            val title = item.title?.toString().orEmpty()
            if (!item.isVisible || item.hasSubMenu() || title.isEmpty()) {
                null
            } else {
                ShellActionItem(
                    itemId = item.itemId,
                    title = title,
                    iconRes = iconRes(item.itemId),
                    primary = item.itemId == R.id.action_sort,
                )
            }
        }

    private fun iconRes(itemId: Int): Int? =
        when (itemId) {
            R.id.action_sort -> R.drawable.ic_sort
            R.id.action_select_all -> R.drawable.ic_select_all
            else -> null
        }
}

/** Compose shell chrome state mirrored from the activity-owned ExplorerChrome. */
data class ShellChromeUiState(
    val title: String = "",
    val navigationIcon: ExplorerNavigationIcon = ExplorerNavigationIcon.MENU,
    val searchVisible: Boolean = false,
    val searchButtonVisible: Boolean = false,
    val searchQuery: String = "",
    val searchFocusRequest: Int = 0,
    val hideKeyboardRequest: Int = 0,
    val breadcrumbs: List<ShellBreadcrumb> = emptyList(),
    val breadcrumbsVisible: Boolean = true,
    val actions: List<ShellActionItem> = emptyList(),
)

/**
 * State holder shared by the Compose top bar and the [ExplorerChrome] bridge.
 * Mutations happen on the main thread and are the single source of truth for chrome UI.
 */
@Suppress("TooManyFunctions")
class ShellChromeController(
    initialTitle: String = "",
) {
    var state by mutableStateOf(ShellChromeUiState(title = initialTitle))
        private set

    var listener: ExplorerChromeListener? = null

    fun updateTitle(title: CharSequence?) {
        val next = title?.toString().orEmpty()
        if (state.title != next) {
            state = state.copy(title = next)
        }
    }

    fun setNavigationIcon(icon: ExplorerNavigationIcon) {
        if (state.navigationIcon != icon) {
            state = state.copy(navigationIcon = icon)
        }
    }

    fun hideSearchButton() {
        if (state.searchButtonVisible) {
            state = state.copy(searchButtonVisible = false)
        }
    }

    fun setSearchButtonVisible(visible: Boolean) {
        if (state.searchButtonVisible != visible) {
            state = state.copy(searchButtonVisible = visible)
        }
    }

    fun showSearch(requestFocus: Boolean) {
        state =
            state.copy(
                searchVisible = true,
                searchButtonVisible = false,
                searchFocusRequest =
                    if (requestFocus) {
                        state.searchFocusRequest + 1
                    } else {
                        state.searchFocusRequest
                    },
            )
    }

    fun restoreSearch(
        query: String,
        requestFocus: Boolean,
    ) {
        state =
            state.copy(
                searchVisible = true,
                searchButtonVisible = false,
                searchQuery = query,
                searchFocusRequest =
                    if (requestFocus) {
                        state.searchFocusRequest + 1
                    } else {
                        state.searchFocusRequest
                    },
            )
    }

    fun hideSearch() {
        state =
            state.copy(
                searchVisible = false,
                searchButtonVisible = true,
                hideKeyboardRequest = state.hideKeyboardRequest + 1,
            )
    }

    fun hideSearchBar() {
        state =
            state.copy(
                searchVisible = false,
                hideKeyboardRequest = state.hideKeyboardRequest + 1,
            )
    }

    fun updateSearchQuery(query: String) {
        if (state.searchQuery != query) {
            state = state.copy(searchQuery = query)
        }
    }

    fun isSearchQueryEmpty(): Boolean = state.searchQuery.isEmpty()

    fun requestHideKeyboard() {
        state = state.copy(hideKeyboardRequest = state.hideKeyboardRequest + 1)
    }

    fun addBreadcrumb(
        title: String,
        path: String,
    ) {
        state = state.copy(breadcrumbs = state.breadcrumbs + ShellBreadcrumb(title, path))
    }

    fun buildBreadcrumbsFromPath(path: String) {
        val built = ShellBreadcrumbs.buildFromPath(path)
        state = state.copy(breadcrumbs = state.breadcrumbs + built)
    }

    fun clearBreadcrumbs() {
        if (state.breadcrumbs.isNotEmpty()) {
            state = state.copy(breadcrumbs = emptyList())
        }
    }

    fun removeLastBreadcrumb() {
        if (state.breadcrumbs.isNotEmpty()) {
            state = state.copy(breadcrumbs = state.breadcrumbs.dropLast(1))
        }
    }

    fun removeBreadcrumbsUpTo(path: String) {
        val next = ShellBreadcrumbs.removeUpTo(state.breadcrumbs, path)
        if (next != state.breadcrumbs) {
            state = state.copy(breadcrumbs = next)
        }
    }

    fun setBreadcrumbsVisible(visible: Boolean) {
        if (state.breadcrumbsVisible != visible) {
            state = state.copy(breadcrumbsVisible = visible)
        }
    }

    fun setActions(actions: List<ShellActionItem>) {
        if (state.actions != actions) {
            state = state.copy(actions = actions)
        }
    }

    fun dispatchSearchButtonClick() {
        listener?.onSearchButtonClicked()
    }

    fun dispatchSearchClearClick() {
        listener?.onSearchClearClicked()
    }

    fun dispatchSearchQueryChanged(query: String) {
        updateSearchQuery(query)
        listener?.onSearchQueryChanged(query)
    }

    fun dispatchBreadcrumbClick(path: String) {
        listener?.onBreadcrumbClicked(path)
    }
}
