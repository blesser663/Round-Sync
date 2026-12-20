package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerOverlayStateTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(name: String) =
        FileItem(remote, name, name, 10, "2026-06-01T00:00:00Z", "text/plain", false, false)

    @Test
    fun fileMenuRequestsReplaceEachOtherWithIncreasingTokens() {
        val overlay = ExplorerOverlayState()
        val firstItem = file("first.txt")
        val secondItem = file("second.txt")

        overlay.showFileMenu(firstItem)
        val first = requireNotNull(overlay.fileMenuRequest)
        assertEquals(firstItem, first.item)

        overlay.showFileMenu(secondItem)
        val second = requireNotNull(overlay.fileMenuRequest)
        assertEquals(secondItem, second.item)
        assertTrue(second.token > first.token)

        assertTrue(overlay.dismissFileMenu())
        assertNull(overlay.fileMenuRequest)
        assertFalse(overlay.dismissFileMenu())
    }

    @Test
    fun resetClearsFabAndFileMenuAndDismissOnlyReportsOpenMenu() {
        val overlay = ExplorerOverlayState()
        overlay.updateFabOpen(true)
        overlay.showFileMenu(file("item.txt"))

        assertTrue(overlay.fabOpen)
        assertNotNull(overlay.fileMenuRequest)

        overlay.reset()

        assertFalse(overlay.fabOpen)
        assertNull(overlay.fileMenuRequest)
        assertFalse(overlay.dismissFileMenu())

        overlay.updateFabOpen(true)
        overlay.closeFab()
        assertFalse(overlay.fabOpen)
    }
}
