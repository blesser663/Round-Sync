package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.RemoteConfig.RemoteListItem

internal sealed interface RemoteListEvent {
    data class Open(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data object AddRemote : RemoteListEvent

    data object RetryLoad : RemoteListEvent

    data object ImportConfiguration : RemoteListEvent

    data class Edit(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class Properties(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class TogglePin(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class ToggleDrawerPin(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class AddToHomeScreen(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class ShowRenameDialog(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class ShowDeleteDialog(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class RenameConfirmed(
        val remote: RemoteListItem,
        val displayName: String,
    ) : RemoteListEvent

    data class DeleteConfirmed(
        val remote: RemoteListItem,
    ) : RemoteListEvent

    data class SetHiddenRemotes(
        val names: Set<String>,
    ) : RemoteListEvent

    data object DismissDialog : RemoteListEvent
}
