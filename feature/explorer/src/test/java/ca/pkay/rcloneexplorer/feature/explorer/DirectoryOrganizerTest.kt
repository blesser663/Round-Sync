package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Test

class DirectoryOrganizerTest {
    private data class Item(
        override val name: String,
        override val size: Long,
        override val modTime: Long,
        override val isDir: Boolean = false,
    ) : ExplorerItem

    private fun sampleItems() =
        mutableListOf(
            Item("b", 20, 10),
            Item("a", 30, 30),
            Item("c", 10, 20),
        )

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
            DirectoryOrganizer.sortBySelection(items, SortField.NAME, ascending = true),
        )
        assertEquals(listOf("a", "b"), items.map { it.name })
        assertEquals(
            SortOrder.SIZE_DESCENDING,
            DirectoryOrganizer.sortBySelection(items, SortField.SIZE, ascending = false),
        )
        assertEquals(listOf("a", "b"), items.map { it.name })
    }

    @Test
    fun selectionSortCoversEveryFieldAndDirection() {
        val nameAscending = sampleItems()
        assertEquals(
            SortOrder.ALPHA_ASCENDING,
            DirectoryOrganizer.sortBySelection(nameAscending, SortField.NAME, ascending = true),
        )
        assertEquals(listOf("a", "b", "c"), nameAscending.map { it.name })

        val nameDescending = sampleItems()
        assertEquals(
            SortOrder.ALPHA_DESCENDING,
            DirectoryOrganizer.sortBySelection(nameDescending, SortField.NAME, ascending = false),
        )
        assertEquals(listOf("c", "b", "a"), nameDescending.map { it.name })

        val dateAscending = sampleItems()
        assertEquals(
            SortOrder.MOD_TIME_ASCENDING,
            DirectoryOrganizer.sortBySelection(dateAscending, SortField.DATE, ascending = true),
        )
        assertEquals(listOf("b", "c", "a"), dateAscending.map { it.name })

        val dateDescending = sampleItems()
        assertEquals(
            SortOrder.MOD_TIME_DESCENDING,
            DirectoryOrganizer.sortBySelection(dateDescending, SortField.DATE, ascending = false),
        )
        assertEquals(listOf("a", "c", "b"), dateDescending.map { it.name })

        val sizeAscending = sampleItems()
        assertEquals(
            SortOrder.SIZE_ASCENDING,
            DirectoryOrganizer.sortBySelection(sizeAscending, SortField.SIZE, ascending = true),
        )
        assertEquals(listOf("c", "b", "a"), sizeAscending.map { it.name })

        val sizeDescending = sampleItems()
        assertEquals(
            SortOrder.SIZE_DESCENDING,
            DirectoryOrganizer.sortBySelection(sizeDescending, SortField.SIZE, ascending = false),
        )
        assertEquals(listOf("a", "b", "c"), sizeDescending.map { it.name })
    }

    @Test
    fun sortCurrentPreservesLegacyOrderAndTokenBehavior() {
        val cases =
            listOf(
                Triple(SortOrder.MOD_TIME_DESCENDING, SortOrder.MOD_TIME_ASCENDING, listOf("a", "c", "b")),
                Triple(SortOrder.MOD_TIME_ASCENDING, SortOrder.MOD_TIME_DESCENDING, listOf("b", "c", "a")),
                Triple(SortOrder.SIZE_DESCENDING, SortOrder.SIZE_ASCENDING, listOf("a", "b", "c")),
                Triple(SortOrder.SIZE_ASCENDING, SortOrder.SIZE_DESCENDING, listOf("c", "b", "a")),
                Triple(SortOrder.ALPHA_ASCENDING, SortOrder.ALPHA_ASCENDING, listOf("a", "b", "c")),
                Triple(SortOrder.ALPHA_DESCENDING, SortOrder.ALPHA_DESCENDING, listOf("c", "b", "a")),
                Triple(0, SortOrder.ALPHA_DESCENDING, listOf("c", "b", "a")),
            )
        cases.forEach { (input, expectedToken, expectedNames) ->
            val items = sampleItems()
            assertEquals(
                expectedToken,
                DirectoryOrganizer.sortCurrent(items, input),
            )
            assertEquals(expectedNames, items.map { it.name })
        }
    }

    @Test
    fun sortOrderTokensKeepLegacyPersistenceValues() {
        assertEquals(1, SortOrder.ALPHA_DESCENDING)
        assertEquals(2, SortOrder.ALPHA_ASCENDING)
        assertEquals(3, SortOrder.MOD_TIME_DESCENDING)
        assertEquals(4, SortOrder.MOD_TIME_ASCENDING)
        assertEquals(5, SortOrder.SIZE_DESCENDING)
        assertEquals(6, SortOrder.SIZE_ASCENDING)
    }
}
