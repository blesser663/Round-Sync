package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class ExplorerSearchTest {
    private val filter = { content: List<String>, query: String ->
        if (query.isEmpty()) content else content.filter { it.contains(query) }
    }

    @Test
    fun emptySearchRestoresDirectoryContentOnce() {
        val content = listOf("alpha", "beta")
        val currentShown = listOf("alpha")

        val next = nextDirectorySearchContent(content, currentShown, "", filter)

        assertEquals(content, next)
    }

    @Test
    fun emptySearchSkipsUpdateWhenDirectoryIsAlreadyShown() {
        val content = listOf("alpha", "beta")

        val next = nextDirectorySearchContent(content, content, "", filter)

        assertNull(next)
    }

    @Test
    fun nonEmptySearchReturnsFilteredContentAndSkipsUnchangedResults() {
        val content = listOf("alpha", "beta", "alpine")

        assertEquals(
            listOf("alpha", "alpine"),
            nextDirectorySearchContent(content, content, "al", filter),
        )
        assertNull(
            nextDirectorySearchContent(
                content,
                listOf("alpha", "alpine"),
                "al",
                filter,
            ),
        )
    }

    @Test
    fun filterReusingInputArrayListReturnsIndependentSnapshot() {
        val content = arrayListOf("alpha", "beta")
        val next = nextDirectorySearchContent(content, emptyList(), "al") { items, _ -> items }

        assertNotSame(content, next)
        assertEquals(content, next)
        (next as MutableList<String>).add("gamma")
        assertEquals(listOf("alpha", "beta"), content)
    }

    @Test
    fun clearButtonClearsRestoredQueryBeforeExitingSearch() {
        assertEquals(SearchClearAction.CLEAR_QUERY, nextSearchClearAction(isQueryEmpty = false))
        assertEquals(SearchClearAction.EXIT_SEARCH, nextSearchClearAction(isQueryEmpty = true))
    }
}
