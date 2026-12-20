package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ca.pkay.rcloneexplorer.Items.FileItem

/**
 * View-scoped overlay state for the explorer: the open FAB and the per-row
 * file menu. The state owner keeps token allocation and back/dismiss
 * transitions testable without a Fragment or Compose host.
 */
internal class ExplorerOverlayState {
    var fabOpen by mutableStateOf(false)
        private set

    var fileMenuRequest by mutableStateOf<ExplorerFileMenuRequest?>(null)
        private set

    private var fileMenuToken = 0L

    fun updateFabOpen(open: Boolean) {
        fabOpen = open
    }

    fun closeFab() {
        fabOpen = false
    }

    fun showFileMenu(item: FileItem) {
        fileMenuRequest = ExplorerFileMenuRequest(item, ++fileMenuToken)
    }

    fun dismissFileMenu(): Boolean {
        if (fileMenuRequest == null) return false
        fileMenuRequest = null
        return true
    }

    fun reset() {
        fabOpen = false
        fileMenuRequest = null
    }
}
