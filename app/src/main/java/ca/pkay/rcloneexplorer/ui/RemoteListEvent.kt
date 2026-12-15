package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.RemoteItem

internal sealed interface RemoteListEvent {
    data class Open(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data object AddRemote : RemoteListEvent

    data object ImportConfiguration : RemoteListEvent

    data class Edit(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class Properties(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class TogglePin(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class ToggleDrawerPin(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class AddToHomeScreen(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class ShowRenameDialog(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class ShowDeleteDialog(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class RenameConfirmed(
        val remote: RemoteItem,
        val displayName: String,
    ) : RemoteListEvent

    data class DeleteConfirmed(
        val remote: RemoteItem,
    ) : RemoteListEvent

    data class SetHiddenRemotes(
        val names: Set<String>,
    ) : RemoteListEvent

    data object DismissDialog : RemoteListEvent
}
