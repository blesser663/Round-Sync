package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TasksViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTag
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTone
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
    val remote = RemoteItem(task.remoteId, task.remoteType.toString())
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
                remoteIconRes = remote.getRemoteIcon(task.remoteType),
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
                remoteIconRes = remote.getRemoteIcon(task.remoteType),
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
                remoteIconRes = remote.getRemoteIcon(task.remoteType),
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

                state.tasks.isEmpty() -> {
                    EmptyTasks(onCreateTask = { onEvent(TaskListEvent.Create) })
                }

                else -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        LazyColumn(
                            modifier =
                                Modifier
                                    .widthIn(max = ListContentMaxWidth)
                                    .fillMaxSize(),
                            contentPadding =
                                androidx.compose.foundation.layout.PaddingValues(
                                    start = RoundSyncSpacing.PageHorizontal,
                                    end = RoundSyncSpacing.PageHorizontal,
                                    top = 4.dp,
                                    bottom = 88.dp,
                                ),
                        ) {
                            items(state.tasks, key = { it.id }) { task ->
                                TaskRow(
                                    row = taskRowUi(task),
                                    task = task,
                                    onEvent = onEvent,
                                )
                            }
                        }
                    }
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
private fun EmptyTasks(onCreateTask: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.taskfragment_no_tasks_warning),
            iconRes = R.drawable.ic_empty_box,
            modifier = Modifier.verticalScroll(rememberScrollState()),
            action = {
                RoundSyncFab(
                    onClick = onCreateTask,
                    contentDescription = stringResource(R.string.add_task),
                    iconRes = R.drawable.ic_add,
                )
            },
        )
    }
}

@Composable
private fun TaskRow(
    row: TaskRowUi,
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.CardVertical / 2),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, RoundSyncTokens.colors.border),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                    .padding(start = RoundSyncSpacing.CardHorizontal, top = 8.dp, end = 4.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(row.remoteIconRes),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = row.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val directionLabel = stringResource(row.directionLabelRes)
                val directionDescription =
                    stringResource(R.string.a11y_task_direction, directionLabel)
                RoundSyncStatusTag(
                    text = directionLabel,
                    tone = RoundSyncStatusTone.Ok,
                    modifier =
                        taskDirectionLabelLayoutModifier()
                            .taskDirectionSemantics(directionDescription),
                )
                TaskOptionsMenu(
                    task = task,
                    onEvent = onEvent,
                )
            }
            Spacer(Modifier.height(4.dp))
            TaskPathColumns(row)
        }
    }
}

@Composable
private fun TaskPathColumns(row: TaskRowUi) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(end = RoundSyncSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraSmall),
    ) {
        TaskPathRow(
            label = stringResource(row.fromLabelRes),
            remoteId = row.fromId,
            path = row.fromPath,
        )
        TaskPathRow(
            label = stringResource(row.toLabelRes),
            remoteId = row.toId,
            path = row.toPath,
        )
    }
}

@Composable
private fun TaskPathRow(
    label: String,
    remoteId: String?,
    path: String,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
        )
        Spacer(Modifier.width(12.dp))
        if (remoteId != null) {
            Text(
                text = remoteId,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(2.dp))
        }
        Text(
            text = path,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TaskOptionsMenu(
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val dismiss = { expanded = false }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.agent1_task_options_content_description),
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
