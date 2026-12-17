package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.SortField

internal sealed interface FilePickerEvent {
    data object Back : FilePickerEvent

    data object Confirm : FilePickerEvent

    data object ToggleSelectAll : FilePickerEvent

    data object Retry : FilePickerEvent

    data class EntryClicked(
        val entry: FilePickerEntry,
    ) : FilePickerEvent

    data class EntryLongClicked(
        val entry: FilePickerEntry,
    ) : FilePickerEvent

    data class ToggleSelection(
        val path: String,
    ) : FilePickerEvent

    data class NavigateTo(
        val path: String,
    ) : FilePickerEvent

    data class SortSelected(
        val field: SortField,
        val ascending: Boolean,
    ) : FilePickerEvent

    data class CreateFolder(
        val name: String,
    ) : FilePickerEvent

    data class SwitchStorage(
        val path: String,
    ) : FilePickerEvent
}
