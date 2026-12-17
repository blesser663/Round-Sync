package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.Items.RemoteItem

/**
 * Owns the Shell's pinned-remote menu id assignment and display state without a
 * legacy NavigationView menu hierarchy.
 */
class ShellDrawerCoordinator(
    private val drawerController: ShellDrawerController,
) {
    private val pinnedRemotesById = LinkedHashMap<Int, RemoteItem>()

    fun pinnedRemote(menuItemId: Int): RemoteItem? = pinnedRemotesById[menuItemId]

    fun nameForPinnedRemote(menuItemId: Int): String? = pinnedRemotesById[menuItemId]?.name

    fun pinnedRemoteIdFor(name: String): Int? = pinnedRemotesById.entries.firstOrNull { it.value.name == name }?.key

    fun renderPinnedRemotes(
        remoteItems: List<RemoteItem>,
        displayNameFor: (RemoteItem) -> String,
    ): List<ShellDrawerRemoteItem> {
        pinnedRemotesById.clear()
        var nextId = FIRST_PINNED_REMOTE_ID
        val drawerRemotes = mutableListOf<ShellDrawerRemoteItem>()
        for (remoteItem in remoteItems) {
            remoteItem.displayName = displayNameFor(remoteItem)
            if (!remoteItem.isDrawerPinned) continue
            val iconRes = remoteItem.getRemoteIcon()
            pinnedRemotesById[nextId] = remoteItem
            drawerRemotes +=
                ShellDrawerRemoteItem(
                    menuItemId = nextId,
                    title = remoteItem.displayName,
                    iconRes = iconRes,
                )
            nextId++
        }
        drawerController.setPinnedRemotes(drawerRemotes)
        return drawerRemotes
    }

    fun clear() {
        pinnedRemotesById.clear()
    }

    companion object {
        const val FIRST_PINNED_REMOTE_ID = 2
    }
}
