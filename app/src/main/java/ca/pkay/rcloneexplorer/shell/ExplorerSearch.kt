package ca.pkay.rcloneexplorer.shell

/**
 * Resolves the single directory-search update that should be handed to the
 * explorer adapter. Returns null when the current adapter content already
 * matches what should be shown. [filter] must return a fresh list for the
 * given content/search pair; a result that reuses [content] is copied.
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
    val results = filter(content, search)
    return when {
        currentShown == results -> null

        // Filter implementations already return a fresh list; copy only when a
        // caller supplied a shared/immutable view or reused the input list.
        results is ArrayList<*> && results !== content -> results

        else -> ArrayList(results)
    }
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
