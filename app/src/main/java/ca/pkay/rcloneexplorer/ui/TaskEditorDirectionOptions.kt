@file:Suppress("MatchingDeclarationName")

package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.SyncDirectionObject

internal data class TaskDirectionOption(
    val direction: Int,
    val label: String,
)

/**
 * Keeps the four validated transfer directions selectable for new tasks while
 * showing a persisted bidirectional direction as the current value instead of
 * clamping it onto the last option. The bidirectional entry is only added when
 * the task already uses it.
 */
internal fun taskDirectionOptions(
    currentDirection: Int,
    standardLabels: List<String>,
    bidirectionalLabel: String,
): List<TaskDirectionOption> {
    val options =
        standardLabels.mapIndexed { index, label ->
            TaskDirectionOption(index + 1, label)
        }
    if (
        currentDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL ||
        currentDirection == SyncDirectionObject.SYNC_BIDIRECTIONAL
    ) {
        return options + TaskDirectionOption(currentDirection, bidirectionalLabel)
    }
    return options
}

internal fun taskDirectionSelectedIndex(
    options: List<TaskDirectionOption>,
    currentDirection: Int,
): Int = options.indexOfFirst { it.direction == currentDirection }.coerceAtLeast(0)
