package ca.pkay.rcloneexplorer.ui

internal data class FilterEditorCallbacks(
    val onTitleChange: (String) -> Unit,
    val onAddEntry: () -> Unit,
    val onEntryChanged: (Int, Int, String) -> Unit,
    val onRemoveEntry: (Int) -> Unit,
    val onSave: () -> Unit,
)
