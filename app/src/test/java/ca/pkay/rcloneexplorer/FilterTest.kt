package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FilterTest {
    @Test
    fun preservesOrderPrefixesAndEmptyPatterns() {
        val filter = Filter(1)
        val rules = listOf(
            FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg"),
            FilterEntry(FilterEntry.FILTER_EXCLUDE, "-tmp/**"),
            FilterEntry(FilterEntry.FILTER_EXCLUDE, "")
        )
        filter.setFilters(rules)
        val newline = System.lineSeparator()
        assertEquals(listOf("+*.jpg", "--tmp/**", "-", "").joinToString(newline), filter.getFiltersRaw())
        assertEquals(rules.map { it.filterType to it.filter }, filter.getFilters().map { it.filterType to it.filter })
        filter.setFilters(emptyList())
        assertEquals("", filter.getFiltersRaw())
    }

    @Test
    fun duplicateRowsCanBeRemovedIndependently() {
        val first = FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")
        val second = FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")
        val rows = mutableListOf(first, second)
        rows.remove(second)
        assertSame(first, rows.single())
    }
}
