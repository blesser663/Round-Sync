package ca.pkay.rcloneexplorer.saf

import android.provider.DocumentsContract.Document
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentSortingRangeTest {
    @Test
    fun sizeAndTimestampComparisonsDoNotOverflowAtIntBoundaries() {
        val small =
            ListItem().apply {
                name = "small"
                size = 1L
                lastModified = 1_000L
            }
        val large =
            ListItem().apply {
                name = "large"
                size = 1L + 4_294_967_296L
                lastModified = 1_000L + 4_294_967_296L
            }
        val bySize = DocumentSorting.comparator("${Document.COLUMN_SIZE} ASC")
        val byTime = DocumentSorting.comparator("${Document.COLUMN_LAST_MODIFIED} ASC")
        assertTrue(bySize.compare(small, large) != 0)
        assertTrue(byTime.compare(small, large) != 0)
        assertTrue(bySize.compare(small, large) > 0)
        assertTrue(byTime.compare(small, large) > 0)
        assertTrue(bySize.compare(large, small) < 0)
        assertTrue(byTime.compare(large, small) < 0)
    }
}
