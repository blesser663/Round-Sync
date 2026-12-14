package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Test

class DirectoryOrganizerTest {
    private data class Item(
        override val name: String,
        override val size: Long,
        override val modTime: Long,
        override val isDir: Boolean = false
    ) : ExplorerItem

    @Test
    fun filterIsCaseInsensitiveAndEmptyReturnsOriginalList() {
        val items = listOf(Item("Alpha.txt", 1, 1), Item("beta.txt", 1, 1))
        assertEquals(items, DirectoryOrganizer.filter(items, ""))
        assertEquals(listOf("Alpha.txt"), DirectoryOrganizer.filter(items, "ALP").map { it.name })
    }

    @Test
    fun selectionSortReturnsExpectedOrderToken() {
        val items = mutableListOf(Item("b", 1, 20), Item("a", 3, 10))
        assertEquals(
            SortOrder.ALPHA_ASCENDING,
            DirectoryOrganizer.sortBySelection(items, SortField.NAME, ascending = true)
        )
        assertEquals(listOf("a", "b"), items.map { it.name })
        assertEquals(
            SortOrder.SIZE_DESCENDING,
            DirectoryOrganizer.sortBySelection(items, SortField.SIZE, ascending = false)
        )
        assertEquals(listOf("a", "b"), items.map { it.name })
    }
}
