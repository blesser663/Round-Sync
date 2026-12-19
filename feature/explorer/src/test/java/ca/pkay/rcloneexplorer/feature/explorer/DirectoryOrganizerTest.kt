package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CancellationException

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

    @Test
    fun optimizedSortMatchesLegacyComparatorsForEveryFieldAndDirection() {
        val comparators =
            listOf(
                SortField.NAME to true to FileComparators.SortAlphaAscending(),
                SortField.NAME to false to FileComparators.SortAlphaDescending(),
                SortField.DATE to true to FileComparators.SortModTimeAscending(),
                SortField.DATE to false to FileComparators.SortModTimeDescending(),
                SortField.SIZE to true to FileComparators.SortSizeAscending(),
                SortField.SIZE to false to FileComparators.SortSizeDescending(),
            )
        val initial = parityItems()
        comparators.forEach { (selection, comparator) ->
            val (field, ascending) = selection
            val expected = legacySort(initial, comparator)
            val actual = initial.toMutableList()
            DirectoryOrganizer.sortBySelection(actual, field, ascending)
            assertEquals("$field ascending=$ascending", expected, actual)
        }
    }

    @Test
    fun optimizedCurrentSortMatchesLegacyComparatorsAndTokens() {
        val cases =
            listOf(
                SortOrder.ALPHA_ASCENDING to FileComparators.SortAlphaAscending(),
                SortOrder.ALPHA_DESCENDING to FileComparators.SortAlphaDescending(),
                SortOrder.MOD_TIME_ASCENDING to FileComparators.SortModTimeAscending(),
                SortOrder.MOD_TIME_DESCENDING to FileComparators.SortModTimeDescending(),
                SortOrder.SIZE_ASCENDING to FileComparators.SortSizeAscending(),
                SortOrder.SIZE_DESCENDING to FileComparators.SortSizeDescending(),
            )
        val initial = parityItems()
        cases.forEach { (token, comparator) ->
            val expected = legacySort(initial, comparator)
            val actual = initial.toMutableList()
            DirectoryOrganizer.sortCurrent(actual, token)
            assertEquals("sort token $token", expected, actual)
        }
        val unknown = initial.toMutableList()
        DirectoryOrganizer.sortCurrent(unknown, 99)
        assertEquals(legacySort(initial, FileComparators.SortAlphaDescending()), unknown)
    }

    @Test
    fun sizeSortKeepsDirectoriesCaseSensitivelyAscendingInBothDirections() {
        val directories =
            listOf(
                Item("adir", 9, 1, isDir = true),
                Item("Bdir", 1, 2, isDir = true),
                Item("Cdir", 5, 3, isDir = true),
            )
        val files =
            listOf(
                Item("small", 1, 1),
                Item("large", 10, 2),
                Item("same-large", 10, 3),
            )
        val ascending = (directories + files).toMutableList()
        DirectoryOrganizer.sortBySelection(ascending, SortField.SIZE, ascending = true)
        assertEquals(
            listOf("Bdir", "Cdir", "adir", "small", "large", "same-large"),
            ascending.map { it.name },
        )

        val descending = (directories + files).toMutableList()
        DirectoryOrganizer.sortBySelection(descending, SortField.SIZE, ascending = false)
        assertEquals(
            listOf("Bdir", "Cdir", "adir", "large", "same-large", "small"),
            descending.map { it.name },
        )
    }

    @Test
    fun alphaSortPlacesDirectoriesFirstAndIsCaseInsensitiveWithStableTies() {
        val items =
            listOf(
                Item("alpha", 1, 1),
                Item("Beta", 2, 2, isDir = true),
                Item("ALPHA", 3, 3),
                Item("beta", 4, 4, isDir = true),
                Item("gamma", 5, 5),
            ).toMutableList()
        DirectoryOrganizer.sortBySelection(items, SortField.NAME, ascending = true)
        assertEquals(
            listOf("Beta", "beta", "alpha", "ALPHA", "gamma"),
            items.map { it.name },
        )
    }

    @Test
    fun timeSortOrdersDirectoriesByModificationTime() {
        val ascending =
            listOf(
                Item("z-dir", 1, 20, isDir = true),
                Item("a-dir", 1, 10, isDir = true),
                Item("new-file", 1, 30),
                Item("old-file", 1, 5),
            ).toMutableList()
        DirectoryOrganizer.sortBySelection(ascending, SortField.DATE, ascending = true)
        assertEquals(
            listOf("a-dir", "z-dir", "old-file", "new-file"),
            ascending.map { it.name },
        )

        val descending =
            listOf(
                Item("z-dir", 1, 20, isDir = true),
                Item("a-dir", 1, 10, isDir = true),
                Item("new-file", 1, 30),
                Item("old-file", 1, 5),
            ).toMutableList()
        DirectoryOrganizer.sortBySelection(descending, SortField.DATE, ascending = false)
        assertEquals(
            listOf("z-dir", "a-dir", "new-file", "old-file"),
            descending.map { it.name },
        )
    }

    @Test
    fun alphaSortHonorsDefaultLocaleLowercasing() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val items = listOf(Item("I", 1, 1), Item("i", 1, 1)).toMutableList()
            DirectoryOrganizer.sortBySelection(items, SortField.NAME, ascending = true)
            assertEquals(
                legacySort(
                    listOf(Item("I", 1, 1), Item("i", 1, 1)),
                    FileComparators.SortAlphaAscending(),
                ),
                items,
            )
            assertEquals(listOf("i", "I"), items.map { it.name })

            Locale.setDefault(Locale.US)
            val usItems = listOf(Item("I", 1, 1), Item("i", 1, 1)).toMutableList()
            DirectoryOrganizer.sortBySelection(usItems, SortField.NAME, ascending = true)
            assertEquals(listOf("I", "i"), usItems.map { it.name })
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun filterPreservesInputOrderAndReturnsEmptyListWhenNothingMatches() {
        val items = listOf(Item("beta", 1, 1), Item("Alpha", 2, 2))
        assertEquals(emptyList<Item>(), DirectoryOrganizer.filter(items, "missing"))
        assertEquals(listOf("Alpha"), DirectoryOrganizer.filter(items, "alp").map { it.name })
    }

    @Test
    fun searchIndexPrecomputesKeysAndMatchesRepeatedFiltering() {
        val items = listOf(Item("Alpha", 1, 1), Item("beta", 1, 2), Item("ALPINE", 1, 3))
        val reads = IntArray(items.size)
        val counted =
            items.mapIndexed { index, item ->
                object : ExplorerItem {
                    override val name: String
                        get() {
                            reads[index]++
                            return item.name
                        }
                    override val size: Long = item.size
                    override val modTime: Long = item.modTime
                    override val isDir: Boolean = item.isDir
                }
            }
        val index = DirectoryOrganizer.searchIndex(counted)
        assertEquals(listOf(1, 1, 1), reads.toList())
        assertEquals(listOf(counted[0], counted[2]), index.filter("al"))
        assertEquals(listOf(counted[1]), index.filter("BET"))
        assertEquals(emptyList<ExplorerItem>(), index.filter("missing"))
        assertEquals(listOf(1, 1, 1), reads.toList())
    }

    @Test
    fun searchIndexHonorsCapturedLocaleLowercasing() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val items = listOf(Item("I", 1, 1), Item("i", 1, 2))
            val index = DirectoryOrganizer.searchIndex(items)
            assertEquals(listOf("i"), index.filter("i").map { it.name })
            assertEquals(listOf("I"), index.filter("I").map { it.name })
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun filterCancellationCheckStopsLongScan() {
        val items = List(200) { index -> Item("item-$index", 1, index.toLong()) }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            DirectoryOrganizer.filter(items, "item") {
                checks++
                if (checks >= 2) {
                    throw CancellationException("cancelled")
                }
            }
        }
        assertEquals(2, checks)
    }

    @Test
    fun searchIndexBuildCancellationCheckStopsLongBuild() {
        val items = List(200) { index -> Item("item-$index", 1, index.toLong()) }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            DirectoryOrganizer.searchIndex(items) {
                checks++
                if (checks >= 2) {
                    throw CancellationException("cancelled")
                }
            }
        }
        assertEquals(2, checks)
    }

    private fun parityItems() =
        listOf(
            Item("b.txt", 20, 10),
            Item("A", 100, 50, isDir = true),
            Item("alpha", 10, 30),
            Item("a", 10, 30),
            Item("c", 5, 10, isDir = true),
            Item("Beta", 20, 5),
            Item("a", 20, 30, isDir = true),
            Item("same-size", 20, 1),
            Item("same-time", 7, 30),
        )

    private fun legacySort(
        content: List<Item>,
        comparator: Comparator<ExplorerItem>,
    ): List<Item> {
        val sorted = content.map { it as ExplorerItem }.toMutableList()
        Collections.sort(sorted, comparator)
        return sorted.map { it as Item }
    }
}
