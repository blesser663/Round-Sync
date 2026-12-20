package ca.pkay.rcloneexplorer.shell

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

private val drawerDestinations =
    mapOf(
        R.id.nav_remotes to ShellDestination.REMOTES,
        R.id.nav_tasks to ShellDestination.TASKS,
        R.id.nav_trigger to ShellDestination.TRIGGER,
        R.id.nav_logs to ShellDestination.LOGS,
        R.id.nav_permissions to ShellDestination.PERMISSIONS,
    )

internal fun ShellDestination.menuItemId(): Int? = drawerDestinations.entries.firstOrNull { it.value == this }?.key

/** Owns selection across the Compose drawer, bottom bar and rail. */
class ShellDrawerCoordinator(
    private val drawerController: ShellDrawerController,
) {
    private val pinnedRemotesById = LinkedHashMap<Int, RemoteItem>()
    private var nextId = FIRST_PINNED_REMOTE_ID
    private var selectedRemoteName: String? = null

    fun pinnedRemote(menuItemId: Int): RemoteItem? = pinnedRemotesById[menuItemId]

    /** A click can arrive from a row that was removed between composition and dispatch. */
    fun selectionFor(id: Int): ShellSelection? {
        val destination = drawerDestinations[id]
        return when {
            destination != null -> ShellSelection.TopLevel(id, destination)
            id == R.id.nav_import -> ShellSelection.ImportConfig(id)
            id == R.id.nav_export -> ShellSelection.ExportConfig(id)
            id in pinnedRemotesById -> ShellSelection.PinnedRemote(id)
            else -> null
        }
    }

    fun select(menuItemId: Int) {
        selectedRemoteName = pinnedRemote(menuItemId)?.name
        drawerController.setSelectedItem(menuItemId)
    }

    fun saveSelection(out: Bundle) {
        out.remove(KEY_SELECTION)
        out.remove(KEY_REMOTE)
        drawerController.state.selectedItemId?.let { out.putInt(KEY_SELECTION, it) }
        selectedRemoteName?.let { out.putString(KEY_REMOTE, it) }
    }

    fun restoreSelection(saved: Bundle?) {
        if (saved == null) return
        val remote = saved.getString(KEY_REMOTE)
        if (remote != null) {
            // Pin IDs are local to this activity. Never select another remote by a stale ID.
            selectedRemoteName = remote
            drawerController.setSelectedItem(idFor(remote))
        } else if (saved.containsKey(KEY_SELECTION)) {
            val id = saved.getInt(KEY_SELECTION)
            if (id in drawerDestinations) select(id)
        }
    }

    private fun idFor(name: String): Int? = pinnedRemotesById.entries.firstOrNull { it.value.name == name }?.key

    fun renderPinnedRemotes(
        remoteItems: List<RemoteItem>,
        displayNameFor: (RemoteItem) -> String,
    ) {
        val previousIds = pinnedRemotesById.entries.associate { it.value.name to it.key }
        pinnedRemotesById.clear()
        val drawerRemotes = mutableListOf<ShellDrawerRemoteItem>()
        for (remote in remoteItems) {
            remote.displayName = displayNameFor(remote)
            if (!remote.isDrawerPinned) continue
            val id = previousIds[remote.name] ?: nextId++
            pinnedRemotesById[id] = remote
            drawerRemotes += ShellDrawerRemoteItem(id, remote.displayName, remote.getRemoteIcon())
        }
        drawerController.setPinnedRemotes(drawerRemotes)
        selectedRemoteName?.let { name ->
            val id = idFor(name)
            if (id == null) selectedRemoteName = null
            drawerController.setSelectedItem(id)
        }
    }

    /** Invalidate old click targets while a pin/unpin refresh is in flight. */
    fun invalidatePins() {
        pinnedRemotesById.clear()
        drawerController.setPinnedRemotes(emptyList())
        if (selectedRemoteName != null) drawerController.setSelectedItem(null)
    }

    private companion object {
        const val FIRST_PINNED_REMOTE_ID = 2
        const val KEY_SELECTION = "shell_drawer_selection"
        const val KEY_REMOTE = "shell_drawer_selection_remote"
    }
}
