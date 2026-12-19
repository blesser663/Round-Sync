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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
            state.remoteFilterId?.let { filterId ->
                val selectedRemote =
                    remember(state.remotes, filterId) {
                        state.remotes.firstOrNull { it.name == filterId }
                    }
                val selectedTask =
                    remember(state.tasks, filterId) {
                        state.tasks.firstOrNull { it.remoteId == filterId }
                    }
                TaskRemoteFilterBar(
                    remoteName = selectedRemote?.displayName ?: filterId,
                    remoteIconRes =
                        selectedRemote?.getRemoteIcon()
                            ?: selectedTask?.let { remoteIconRes(it.remoteType) }
                            ?: R.drawable.ic_cloud,
                    onClear = { onEvent(TaskListEvent.ClearRemoteFilter) },
                )
            }
            if (filteredTasks.isEmpty()) {
                FilteredTasksEmpty(
                    onClear = { onEvent(TaskListEvent.ClearRemoteFilter) },
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    contentPadding =
                        PaddingValues(
                            start = RoundSyncSpacing.PageHorizontal,
                            end = RoundSyncSpacing.PageHorizontal,
                            top = 6.dp,
                            bottom = 88.dp,
                        ),
                ) {
                    items(filteredTasks, key = { it.id }) { task ->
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
    }
}

@Composable
private fun TaskRemoteFilterBar(
    remoteName: String,
    remoteIconRes: Int,
    onClear: () -> Unit,
) {
    val clearLabel = stringResource(R.string.tasks_clear_remote_filter)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = RoundSyncSpacing.PageHorizontal,
                    end = RoundSyncSpacing.PageHorizontal,
                    top = 6.dp,
                ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundSyncFilterChip(
            label = remoteName,
            selected = true,
            onClick = onClear,
            iconRes = remoteIconRes,
            modifier =
                Modifier.semantics {
                    contentDescription = remoteName
                },
        )
        TextButton(
            onClick = onClear,
            modifier =
                Modifier.semantics {
                    contentDescription = clearLabel
                },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = clearLabel,
                color = MaterialTheme.colorScheme.primary,
            )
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
