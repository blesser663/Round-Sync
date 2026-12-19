package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerViewModelStateTest {
    private val remote = RemoteItem("drive", "drive")

    private fun item(
        name: String,
        isDir: Boolean = false,
    ) = FileItem(
        remote = remote,
        path = "//drive/$name",
        name = name,
        size = 1,
        modTime = "2026-01-01T00:00:00Z",
        mimeType = if (isDir) "inode/directory" else "text/plain",
        isDir = isDir,
        startAtRoot = false,
    )

    @Test
    fun setDirectoryCopiesItemsAndClearsPreviousSelection() {
        val viewModel = RemoteFolderPickerViewModel()
        val first = item("first")
        viewModel.toggleSelection(first)

        val items = mutableListOf(item("folder", isDir = true))
        viewModel.setDirectory(items)
        items.add(item("late"))

        val state = viewModel.state.value
        assertEquals(listOf("folder"), state.items.map { it.name })
        assertTrue(state.initialized)
        assertFalse(state.hasSelection)
        assertTrue(state.selectedItems.isEmpty())
    }

    @Test
    fun clearDirectoryDropsListingAndSelectionButKeepsDisplayAndSearchState() {
        val viewModel = RemoteFolderPickerViewModel()
        viewModel.setDisplaySettings(
            wrapFileNames = false,
            thumbnailsVisible = true,
            thumbnailSizeLimit = 1234L,
        )
        viewModel.setSearchMode(true)
        viewModel.requestScroll(4)
        viewModel.setDirectory(listOf(item("a")))
        viewModel.toggleSelection(item("a"))

        viewModel.clearDirectory()

        val state = viewModel.state.value
        assertTrue(state.items.isEmpty())
        assertFalse(state.initialized)
        assertFalse(state.hasSelection)
        assertTrue(state.searchMode)
        assertFalse(state.wrapFileNames)
        assertTrue(state.thumbnailsVisible)
        assertEquals(1234L, state.thumbnailSizeLimit)
        assertEquals(4, state.scrollPosition)
        assertEquals(1, state.scrollToken)
    }

    @Test
    fun updateDirectoryKeepsOnlySelectionsStillPresentInSnapshot() {
        val viewModel = RemoteFolderPickerViewModel()
        val kept = item("kept")
        val removed = item("removed")
        viewModel.setDirectory(listOf(kept, removed))
        viewModel.setSelection(listOf(kept, removed))

        viewModel.updateDirectory(listOf(kept, item("new")))

        val state = viewModel.state.value
        assertEquals(listOf("kept", "new"), state.items.map { it.name })
        assertEquals(listOf(kept), state.selectedItems)
        assertTrue(state.initialized)
    }

    @Test
    fun updateDirectoryKeepsSelectionForEqualReplacementSnapshot() {
        val viewModel = RemoteFolderPickerViewModel()
        val selected = item("kept")
        viewModel.setDirectory(listOf(selected))
        viewModel.setSelection(listOf(selected))

        val replacement = item("kept")
        viewModel.updateDirectory(listOf(replacement))

        assertEquals(listOf(replacement), viewModel.state.value.items)
        assertEquals(listOf(selected), viewModel.state.value.selectedItems)
    }

    @Test
    fun togglingSelectionAddsAndRemovesItemInOrder() {
        val viewModel = RemoteFolderPickerViewModel()
        val first = item("first")
        val second = item("second")

        viewModel.toggleSelection(first)
        viewModel.toggleSelection(second)
        assertEquals(listOf(first, second), viewModel.state.value.selectedItems)
        assertTrue(viewModel.state.value.hasSelection)

        viewModel.toggleSelection(first)
        assertEquals(listOf(second), viewModel.state.value.selectedItems)
        viewModel.toggleSelection(second)
        assertFalse(viewModel.state.value.hasSelection)
    }

    @Test
    fun setSelectionCopiesCallerListAndSetSortedItemsKeepsSelection() {
        val viewModel = RemoteFolderPickerViewModel()
        val first = item("first")
        val second = item("second")
        val selected = mutableListOf(first)
        viewModel.setDirectory(listOf(first, second))
        viewModel.setSelection(selected)
        selected.add(second)

        assertEquals(listOf(first), viewModel.state.value.selectedItems)

        viewModel.setSortedItems(listOf(second, first))
        val state = viewModel.state.value
        assertEquals(listOf("second", "first"), state.items.map { it.name })
        assertEquals(listOf(first), state.selectedItems)
        assertTrue(state.initialized)
    }

    @Test
    fun requestScrollAlwaysIncrementsTokenAndTargetsLatestPosition() {
        val viewModel = RemoteFolderPickerViewModel()
        assertNull(viewModel.state.value.scrollPosition)
        assertEquals(0, viewModel.state.value.scrollToken)

        viewModel.requestScroll(2)
        viewModel.requestScroll(2)

        val state = viewModel.state.value
        assertEquals(2, state.scrollPosition)
        assertEquals(2, state.scrollToken)
    }
}
