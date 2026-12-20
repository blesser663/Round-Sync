package ca.pkay.rcloneexplorer.feature.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePickerSortStabilityTest {
    private val root = "/storage/root"

    private val entries =
        listOf(
            FilePickerEntry("b", "$root/b", 20, 200, false),
            FilePickerEntry("dir", "$root/dir", 0, 50, true),
            FilePickerEntry("a", "$root/a", 10, 100, false),
        )

    @Test
    fun sortListingPreservesEveryValidSortOrderToken() {
        val expectedNames =
            mapOf(
                SortOrder.ALPHA_ASCENDING to listOf("dir", "a", "b"),
                SortOrder.ALPHA_DESCENDING to listOf("dir", "b", "a"),
                SortOrder.MOD_TIME_ASCENDING to listOf("dir", "a", "b"),
                SortOrder.MOD_TIME_DESCENDING to listOf("dir", "b", "a"),
                SortOrder.SIZE_ASCENDING to listOf("dir", "a", "b"),
                SortOrder.SIZE_DESCENDING to listOf("dir", "b", "a"),
            )
        expectedNames.forEach { (token, names) ->
            val listing = FilePickerLogic.sortListing(entries, token)
            assertEquals("token $token", token, listing.sortOrder)
            assertEquals("token $token", names, listing.entries.map { it.name })
        }
    }

    @Test
    fun sortListingNormalizesUnknownTokenToLegacyAlphaDescending() {
        val listing = FilePickerLogic.sortListing(entries, 99)
        assertEquals(SortOrder.ALPHA_DESCENDING, listing.sortOrder)
        assertEquals(listOf("dir", "b", "a"), listing.entries.map { it.name })
    }

    @Test
    fun dialogTokenMappingReadsAscendingAndDescendingConsistently() {
        val ascTokens =
            listOf(
                SortOrder.ALPHA_ASCENDING,
                SortOrder.MOD_TIME_ASCENDING,
                SortOrder.SIZE_ASCENDING,
            )
        val descTokens =
            listOf(
                SortOrder.ALPHA_DESCENDING,
                SortOrder.MOD_TIME_DESCENDING,
                SortOrder.SIZE_DESCENDING,
            )
        ascTokens.forEach { assertTrue(FilePickerLogic.isAscending(it)) }
        descTokens.forEach { assertFalse(FilePickerLogic.isAscending(it)) }
        assertEquals(SortField.NAME, FilePickerLogic.sortFieldFor(SortOrder.ALPHA_DESCENDING))
        assertEquals(SortField.DATE, FilePickerLogic.sortFieldFor(SortOrder.MOD_TIME_ASCENDING))
        assertEquals(SortField.SIZE, FilePickerLogic.sortFieldFor(SortOrder.SIZE_DESCENDING))
    }
}
