package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerSelectionControllerTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String = name,
        size: Long = 10,
    ) = FileItem(remote, path, name, size, "2026-06-01T00:00:00Z", "text/plain", false, false)

    @Test
    fun toggleSelectAllAndClearSelectionRespectMoveMode() {
        val controller = ExplorerSelectionController()
        val first = file("a.txt")
        val second = file("b.txt")
        val normal = ExplorerUiState(items = listOf(first, second), initialized = true)

        val selected = controller.toggle(normal, first)
        assertEquals(listOf(first), selected.selectedItems)
        val deselected = controller.toggle(selected, first)
        assertTrue(deselected.selectedItems.isEmpty())

        assertEquals(listOf(first, second), controller.selectAll(normal).selectedItems)
        assertTrue(
            controller
                .selectAll(normal.copy(selectedItems = listOf(first, second)))
                .selectedItems
                .isEmpty(),
        )
        assertTrue(controller.clearSelection(selected).selectedItems.isEmpty())
        assertSame(normal, controller.clearSelection(normal))

        val moving = normal.copy(moveMode = true, selectedItems = listOf(first))
        assertSame(moving, controller.toggle(moving, second))
        assertSame(moving, controller.selectAll(moving))
    }

    @Test
    fun moveTransitionsMirrorLegacyFields() {
        val controller = ExplorerSelectionController()
        val item = file("a.txt")
        val state = ExplorerUiState(currentPath = "//drive", items = listOf(item), initialized = true)

        assertSame(state, controller.startMove(state, emptyList()))
        val started = controller.startMove(state, listOf(item))
        assertTrue(started.selectedItems.isEmpty())
        assertTrue(started.moveMode)
        assertEquals(listOf(item), started.moveItems)
        assertEquals("//drive", started.moveStartPath)

        assertNull(controller.confirmMoveFields(started.copy(initialized = false)))
        val ready = started.copy(initialized = true, loading = false)
        val confirmed = controller.confirmMoveFields(ready)!!
        assertTrue(confirmed.selectedItems.isEmpty())
        assertEquals(false, confirmed.moveMode)
        assertTrue(confirmed.moveItems.isEmpty())
        assertNull(confirmed.moveStartPath)

        val cancelledKeepStart =
            controller.cancelMoveFields(
                ready.copy(selectedItems = listOf(item)),
                clearStartPath = false,
            )
        assertTrue(cancelledKeepStart.selectedItems.isEmpty())
        assertEquals(false, cancelledKeepStart.moveMode)
        assertEquals("//drive", cancelledKeepStart.moveStartPath)
        assertNull(controller.cancelMoveFields(ready, clearStartPath = true).moveStartPath)
    }

    @Test
    fun deferredSelectionFiltersByIdentityAndClearsOnInteraction() {
        val controller = ExplorerSelectionController()
        val first = file("a.txt", size = 10)
        val second = file("b.txt")
        val refreshedFirst = file("a.txt", size = 99)

        controller.deferRestoredSelection(listOf(first, second))
        assertEquals(listOf(first, second), controller.deferredSelectionOrNull())
        assertEquals(
            listOf(refreshedFirst),
            controller.consumeDeferredSelection(listOf(refreshedFirst)),
        )
        assertNull(controller.deferredSelectionOrNull())
        assertNull(controller.consumeDeferredSelection(listOf(first)))

        assertEquals(
            listOf(refreshedFirst),
            controller.filterSelectionByIdentity(listOf(first, second), listOf(refreshedFirst)),
        )
        assertTrue(controller.filterSelectionByIdentity(emptyList(), listOf(first)).isEmpty())

        controller.deferRestoredSelection(listOf(first))
        controller.clearDeferred()
        assertNull(controller.deferredSelectionOrNull())

        controller.deferRestoredSelection(listOf(first))
        controller.toggle(ExplorerUiState(items = listOf(first)), first)
        assertNull(controller.deferredSelectionOrNull())
    }
}
