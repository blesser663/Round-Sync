package ca.pkay.rcloneexplorer.ui

internal data class TriggerEditorCallbacks(
    val onTitleChange: (String) -> Unit,
    val onEnabledChange: (Boolean) -> Unit,
    val onTypeSelected: (Int) -> Unit,
    val onIntervalSelected: (Int) -> Unit,
    val onTimeChange: (Int, Int) -> Unit,
    val onWeekdayChange: (Int, Boolean) -> Unit,
    val onTargetTaskSelected: (Long) -> Unit,
    val onSave: () -> Unit,
)
