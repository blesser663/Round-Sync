package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.file.DirectoryOrganizer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectoryOrganizerTest {
    private val remote = RemoteItem("test", "drive")
    private fun item(name: String, size: Long, time: String, isDir: Boolean = false) =
        FileItem(remote, "/$name", name, size, time, "text/plain", isDir, false)

    @Test
    fun filterIsCaseInsensitiveAndEmptyReturnsOriginalList() {
        val items = listOf(item("Alpha.txt", 1, "2020-01-01T00:00:00Z"), item("beta.txt", 1, "2020-01-01T00:00:00Z"))
        assertEquals(items, DirectoryOrganizer.filter(items, ""))
        assertEquals(listOf("Alpha.txt"), DirectoryOrganizer.filter(items, "ALP").map { it.name })
    }

    @Test
    fun selectionSortReturnsExpectedOrderToken() {
        val items = mutableListOf(
            item("b", 1, "2020-01-02T00:00:00Z"),
            item("a", 3, "2020-01-01T00:00:00Z")
        )
        assertEquals(SortDialog.ALPHA_ASCENDING, DirectoryOrganizer.sortBySelection(items, R.id.radio_sort_name, R.id.radio_sort_ascending))
        assertEquals(listOf("a", "b"), items.map { it.name })
        assertEquals(SortDialog.SIZE_DESCENDING, DirectoryOrganizer.sortBySelection(items, R.id.radio_sort_size, R.id.radio_sort_descending))
        assertEquals(listOf("a", "b"), items.map { it.name })
    }
}
