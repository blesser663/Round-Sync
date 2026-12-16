package ca.pkay.rcloneexplorer.shell

import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A pinned remote shown in the Compose navigation drawer. */
data class ShellDrawerRemoteItem(
    val menuItemId: Int,
    val title: String,
    @DrawableRes val iconRes: Int,
)

/** State rendered by the Compose navigation drawer. */
data class ShellDrawerUiState(
    val selectedItemId: Int? = null,
    val permissionsVisible: Boolean = false,
    val pinnedRemotes: List<ShellDrawerRemoteItem> = emptyList(),
)

/** State holder connecting MainActivity's menu model to the Compose drawer. */
class ShellDrawerController {
    var state by mutableStateOf(ShellDrawerUiState())
        private set

    fun setSelectedItem(menuItemId: Int?) {
        if (state.selectedItemId != menuItemId) {
            state = state.copy(selectedItemId = menuItemId)
        }
    }

    fun setPermissionsVisible(visible: Boolean) {
        if (state.permissionsVisible != visible) {
            state = state.copy(permissionsVisible = visible)
        }
    }

    fun setPinnedRemotes(remotes: List<ShellDrawerRemoteItem>) {
        if (state.pinnedRemotes != remotes) {
            state = state.copy(pinnedRemotes = remotes)
        }
    }
}
