package ca.pkay.rcloneexplorer.shell

/**
 * Resolves the single directory-search update that should be handed to the
 * explorer adapter. Returns null when the current adapter content already
 * matches what should be shown.
 */
internal fun <T> nextDirectorySearchContent(
    content: List<T>,
    currentShown: List<T>,
    search: String,
    filter: (List<T>, String) -> List<T>,
): List<T>? {
    if (search.isEmpty()) {
        return if (currentShown == content) null else content
    }
    val results = ArrayList(filter(content, search))
    return if (currentShown == results) null else results
}

/** Result of pressing the search clear button while search mode is active. */
internal enum class SearchClearAction {
    EXIT_SEARCH,
    CLEAR_QUERY,
}

/**
 * Keeps a restored non-empty query visible by clearing the text first; only an
 * already-empty query exits search mode.
 */
internal fun nextSearchClearAction(isQueryEmpty: Boolean): SearchClearAction =
    if (isQueryEmpty) SearchClearAction.EXIT_SEARCH else SearchClearAction.CLEAR_QUERY
