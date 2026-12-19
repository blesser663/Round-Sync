package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.remoteIconRes
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListRow
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

private const val REMOTE_FILTER_MENU_MAX_HEIGHT_DP = 320

internal data class RemoteFilterOption(
    val id: String,
    val label: String,
    val iconRes: Int,
)

internal fun remoteFilterOptions(state: TasksViewModel.UiState): List<RemoteFilterOption> =
    if (state.remotes.isNotEmpty()) {
        state.remotes.map { remote ->
            RemoteFilterOption(
                id = remote.name,
                label = remote.displayName,
                iconRes = remote.getRemoteIcon(),
            )
        }
    } else {
        state.tasks
            .associateBy { it.remoteId }
            .filterKeys { it.isNotBlank() }
            .map { (remoteId, task) ->
                RemoteFilterOption(
                    id = remoteId,
                    label = remoteId,
                    iconRes = remoteIconRes(task.remoteType),
                )
            }
    }

@Composable
internal fun remoteFilterLabel(
    state: TasksViewModel.UiState,
    filterId: String?,
): String = state.selectedRemote?.displayName ?: filterId ?: stringResource(R.string.tasks_filter_by_remote)

internal fun remoteFilterIcon(
    state: TasksViewModel.UiState,
    filterId: String?,
): Int {
    if (filterId == null) return R.drawable.ic_filter_list
    val selectedTask = state.tasks.firstOrNull { it.remoteId == filterId }
    return state.selectedRemote?.getRemoteIcon()
        ?: selectedTask?.let { remoteIconRes(it.remoteType) }
        ?: R.drawable.ic_cloud
}

@Composable
internal fun TaskRemoteFilterBar(
    state: TasksViewModel.UiState,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onEvent: (TaskListEvent) -> Unit,
) {
    val filterId = state.remoteFilterId
    val options = remember(state.remotes, state.tasks) { remoteFilterOptions(state) }
    val filterLabel = remoteFilterLabel(state, filterId)
    val filterIcon = remoteFilterIcon(state, filterId)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 6.dp,
                ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundSyncFilterChip(
                label = filterLabel,
                selected = filterId != null,
                onClick = { onExpandedChange(!expanded) },
                iconRes = filterIcon,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (filterId != null) {
                TaskRemoteFilterClearButton(
                    onClear = {
                        onExpandedChange(false)
                        onEvent(TaskListEvent.ClearRemoteFilter)
                    },
                )
            }
        }
        if (expanded) {
            RemoteFilterMenu(
                options = options,
                selectedFilterId = filterId,
                onSelect = { remoteId ->
                    onExpandedChange(false)
                    onEvent(TaskListEvent.SetRemoteFilter(remoteId))
                },
            )
        }
    }
}

@Composable
private fun TaskRemoteFilterClearButton(onClear: () -> Unit) {
    TextButton(onClick = onClear) {
        Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.tasks_clear_remote_filter),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun RemoteFilterMenu(
    options: List<RemoteFilterOption>,
    selectedFilterId: String?,
    onSelect: (String?) -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        shadowElevation = 2.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .heightIn(max = REMOTE_FILTER_MENU_MAX_HEIGHT_DP.dp)
                    .verticalScroll(rememberScrollState()),
        ) {
            RoundSyncListRow(
                title = stringResource(R.string.tasks_all_tasks),
                leadingIconRes = R.drawable.ic_cloud,
                selected = selectedFilterId == null,
                onClick = { onSelect(null) },
            )
            options.forEach { option ->
                RoundSyncListRow(
                    title = option.label,
                    leadingIconRes = option.iconRes,
                    selected = option.id == selectedFilterId,
                    onClick = { onSelect(option.id) },
                )
            }
        }
    }
}
