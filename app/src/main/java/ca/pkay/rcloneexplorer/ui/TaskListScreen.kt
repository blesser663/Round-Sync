package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.remoteIconRes
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncListRow
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal data class TaskRowUi(
    val title: String,
    val remoteIconRes: Int,
    val directionLabelRes: Int,
    val fromLabelRes: Int,
    val fromId: String?,
    val fromPath: String,
    val toLabelRes: Int,
    val toId: String?,
    val toPath: String,
)

internal fun taskRowUi(task: Task): TaskRowUi {
    val iconRes = remoteIconRes(task.remoteType)
    val remoteId = "${task.remoteId}:"
    val directionLabelRes =
        when (task.direction) {
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
            -> R.string.copy

            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL,
            -> R.string.bisync

            else -> R.string.sync
        }
    return when (task.direction) {
        SyncDirectionObject.SYNC_REMOTE_TO_LOCAL,
        SyncDirectionObject.COPY_REMOTE_TO_LOCAL,
        -> {
            TaskRowUi(
                title = task.title,
                remoteIconRes = iconRes,
                directionLabelRes = directionLabelRes,
                fromLabelRes = R.string.task_item_label_from,
                fromId = remoteId,
                fromPath = task.remotePath,
                toLabelRes = R.string.task_item_label_to,
                toId = null,
                toPath = task.localPath,
            )
        }

        SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
        SyncDirectionObject.SYNC_BIDIRECTIONAL,
        -> {
            TaskRowUi(
                title = task.title,
                remoteIconRes = iconRes,
                directionLabelRes = directionLabelRes,
                fromLabelRes = R.string.task_item_label_from_bisync,
                fromId = remoteId,
                fromPath = task.remotePath,
                toLabelRes = R.string.task_item_label_to_bisync,
                toId = null,
                toPath = task.localPath,
            )
        }

        else -> {
            TaskRowUi(
                title = task.title,
                remoteIconRes = iconRes,
                directionLabelRes = directionLabelRes,
                fromLabelRes = R.string.task_item_label_from,
                fromId = null,
                fromPath = task.localPath,
                toLabelRes = R.string.task_item_label_to,
                toId = remoteId,
                toPath = task.remotePath,
            )
        }
    }
}

internal sealed interface TaskListEvent {
    data object Create : TaskListEvent

    data class Start(
        val task: Task,
    ) : TaskListEvent

    data class Edit(
        val task: Task,
    ) : TaskListEvent

    data class Copy(
        val task: Task,
    ) : TaskListEvent

    data class Delete(
        val task: Task,
    ) : TaskListEvent

    data class CopyId(
        val task: Task,
    ) : TaskListEvent

    data class Pin(
        val task: Task,
    ) : TaskListEvent

    data class SetRemoteFilter(
        val remoteId: String?,
    ) : TaskListEvent

    data object ClearRemoteFilter : TaskListEvent
}

@Composable
internal fun TaskListScreen(
    state: TasksViewModel.UiState,
    onEvent: (TaskListEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                state.loading -> {
                    RoundSyncLoadingState(label = stringResource(R.string.tasks_loading))
                }

                state.tasks.isEmpty() && state.remoteFilterId == null -> {
                    EmptyTasks(onCreateTask = { onEvent(TaskListEvent.Create) })
                }

                else -> {
                    TaskListContent(state = state, onEvent = onEvent)
                    RoundSyncFab(
                        onClick = { onEvent(TaskListEvent.Create) },
                        contentDescription = stringResource(R.string.add_task),
                        iconRes = R.drawable.ic_add,
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskListContent(
    state: TasksViewModel.UiState,
    onEvent: (TaskListEvent) -> Unit,
) {
    val filteredTasks =
        remember(state.tasks, state.remoteFilterId) {
            state.filteredTasks
        }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = ListContentMaxWidth)
                    .fillMaxSize(),
        ) {
            TaskRemoteFilterBar(state = state, onEvent = onEvent)
            TaskListBody(
                tasks = filteredTasks,
                onEvent = onEvent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TaskListBody(
    tasks: List<Task>,
    onEvent: (TaskListEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tasks.isEmpty()) {
        FilteredTasksEmpty(
            onClear = { onEvent(TaskListEvent.ClearRemoteFilter) },
            modifier = modifier,
        )
    } else {
        LazyColumn(
            modifier =
                modifier
                    .fillMaxWidth(),
            contentPadding =
                PaddingValues(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 6.dp,
                    bottom = 88.dp,
                ),
        ) {
            items(tasks, key = { it.id }) { task ->
                val row =
                    remember(
                        task.title,
                        task.remoteId,
                        task.remoteType,
                        task.remotePath,
                        task.localPath,
                        task.direction,
                    ) {
                        taskRowUi(task)
                    }
                TaskRow(
                    row = row,
                    task = task,
                    onEvent = onEvent,
                )
            }
        }
    }
}

private data class RemoteFilterOption(
    val id: String,
    val label: String,
    val iconRes: Int,
)

private fun remoteFilterOptions(state: TasksViewModel.UiState): List<RemoteFilterOption> =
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
private fun remoteFilterLabel(
    state: TasksViewModel.UiState,
    filterId: String?,
): String = state.selectedRemote?.displayName ?: filterId ?: stringResource(R.string.tasks_filter_by_remote)

private fun remoteFilterIcon(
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
private fun TaskRemoteFilterBar(
    state: TasksViewModel.UiState,
    onEvent: (TaskListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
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
                onClick = { expanded = !expanded },
                iconRes = filterIcon,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (filterId != null) {
                TaskRemoteFilterClearButton(onClear = { onEvent(TaskListEvent.ClearRemoteFilter) })
            }
        }
        if (expanded) {
            RemoteFilterMenu(
                options = options,
                selectedFilterId = filterId,
                onSelect = { remoteId ->
                    expanded = false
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
        Column {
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

@Composable
private fun FilteredTasksEmpty(
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.tasks_no_remote_tasks),
            description = stringResource(R.string.tasks_no_remote_tasks_description),
            iconRes = R.drawable.ic_empty_box,
            action = {
                RoundSyncButton(
                    text = stringResource(R.string.tasks_clear_remote_filter),
                    onClick = onClear,
                )
            },
        )
    }
}

@Composable
private fun EmptyTasks(onCreateTask: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.taskfragment_no_tasks_warning),
            description = stringResource(R.string.wave8_tasks_empty_description),
            iconRes = R.drawable.ic_empty_box,
            modifier = Modifier.verticalScroll(rememberScrollState()),
            action = {
                RoundSyncButton(
                    text = stringResource(R.string.add_task),
                    onClick = onCreateTask,
                    iconRes = R.drawable.ic_add,
                )
            },
        )
    }
}

@Composable
internal fun TaskOptionsMenu(
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val dismiss = { expanded = false }
    val tokens = RoundSyncTokens.colors
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier =
                Modifier.background(
                    color = if (expanded) tokens.softAccent else Color.Transparent,
                    shape = CircleShape,
                ),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.agent1_task_options_content_description),
                tint = if (expanded) tokens.onSoftAccent else tokens.secondaryText,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismiss,
        ) {
            TaskPrimaryMenuItems(task, onEvent, dismiss)
            TaskSecondaryMenuItems(task, onEvent, dismiss)
        }
    }
}

@Composable
private fun TaskPrimaryMenuItems(
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    TaskMenuItem(
        labelRes = R.string.start_task,
        iconRes = R.drawable.ic_cloud_download_black_24dp,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.Start(task))
        },
    )
    TaskMenuItem(
        labelRes = R.string.edit,
        iconRes = R.drawable.ic_edit_black,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.Edit(task))
        },
    )
    TaskMenuItem(
        labelRes = R.string.copy,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.Copy(task))
        },
    )
}

@Composable
private fun TaskSecondaryMenuItems(
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    TaskMenuItem(
        labelRes = R.string.delete,
        iconRes = R.drawable.ic_delete_black,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.Delete(task))
        },
    )
    TaskMenuItem(
        labelRes = R.string.copy_taskid,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.CopyId(task))
        },
    )
    TaskMenuItem(
        labelRes = R.string.pin_to_dektop,
        onClick = {
            onDismiss()
            onEvent(TaskListEvent.Pin(task))
        },
    )
}

@Composable
private fun TaskMenuItem(
    labelRes: Int,
    onClick: () -> Unit,
    iconRes: Int? = null,
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        leadingIcon =
            if (iconRes != null) {
                {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                    )
                }
            } else {
                null
            },
        onClick = onClick,
    )
}
