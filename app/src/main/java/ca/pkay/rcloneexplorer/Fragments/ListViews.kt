package ca.pkay.rcloneexplorer.Fragments

internal enum class TriggerScreen { NEEDS_TASK, EMPTY, LIST }

internal fun triggerScreen(
    hasTasks: Boolean,
    count: Int,
) = when {
    !hasTasks -> TriggerScreen.NEEDS_TASK
    count == 0 -> TriggerScreen.EMPTY
    else -> TriggerScreen.LIST
}
