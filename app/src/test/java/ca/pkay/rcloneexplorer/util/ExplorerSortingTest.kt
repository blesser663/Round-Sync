package ca.pkay.rcloneexplorer.util

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExplorerSortingTest {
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
    fun sortOrderPreferenceKeyMatchesLegacyPersistence() {
        assertEquals("ca.pkay.rcexplorer.sort_order", SORT_ORDER_PREF_KEY)
    }

    @Test
    fun dialogSelectionMapsEverySortFieldAndDirection() {
        assertDialogSort(
            fieldId = R.id.radio_sort_name,
            orderId = R.id.radio_sort_ascending,
            expectedSort = SortOrder.ALPHA_ASCENDING,
            expectedNames = listOf("a", "b", "c"),
        )
        assertDialogSort(
            fieldId = R.id.radio_sort_name,
            orderId = R.id.radio_sort_descending,
            expectedSort = SortOrder.ALPHA_DESCENDING,
            expectedNames = listOf("c", "b", "a"),
        )
        assertDialogSort(
            fieldId = R.id.radio_sort_date,
            orderId = R.id.radio_sort_ascending,
            expectedSort = SortOrder.MOD_TIME_ASCENDING,
            expectedNames = listOf("b", "c", "a"),
        )
        assertDialogSort(
            fieldId = R.id.radio_sort_date,
            orderId = R.id.radio_sort_descending,
            expectedSort = SortOrder.MOD_TIME_DESCENDING,
            expectedNames = listOf("a", "c", "b"),
        )
        assertDialogSort(
            fieldId = R.id.radio_sort_size,
            orderId = R.id.radio_sort_ascending,
            expectedSort = SortOrder.SIZE_ASCENDING,
            expectedNames = listOf("c", "b", "a"),
        )
        assertDialogSort(
            fieldId = R.id.radio_sort_size,
            orderId = R.id.radio_sort_descending,
            expectedSort = SortOrder.SIZE_DESCENDING,
            expectedNames = listOf("a", "b", "c"),
        )
    }

    private fun assertDialogSort(
        fieldId: Int,
        orderId: Int,
        expectedSort: SortOrder,
        expectedNames: List<String>,
    ) {
        val items = sampleItems()
        assertEquals(
            expectedSort,
            ExplorerSorting.sortByDialogSelection(items, fieldId, orderId),
        )
        assertEquals(expectedNames, items.map { it.name })
    }

    @Test
    fun unknownSortOptionLeavesOrderAndTokenUntouched() {
        val items = sampleItems()
        assertNull(
            ExplorerSorting.sortByDialogSelection(
                items,
                Int.MAX_VALUE,
                R.id.radio_sort_ascending,
            ),
        )
        assertEquals(listOf("b", "a", "c"), items.map { it.name })
    }

    @Test
    fun currentSortDelegatesToDirectoryOrganizerBehavior() {
        val items = sampleItems()
        assertEquals(
            SortOrder.MOD_TIME_ASCENDING,
            ExplorerSorting.sortCurrent(items, SortOrder.MOD_TIME_DESCENDING),
        )
        assertEquals(listOf("a", "c", "b"), items.map { it.name })
    }
}
