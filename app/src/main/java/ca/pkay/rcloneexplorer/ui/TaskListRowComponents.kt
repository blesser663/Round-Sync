package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTag
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun TaskRow(
    row: TaskRowUi,
    task: Task,
    onEvent: (TaskListEvent) -> Unit,
) {
    val tokens = RoundSyncTokens.colors
    val directionLabel = stringResource(row.directionLabelRes)
    val directionDescription = stringResource(R.string.a11y_task_direction, directionLabel)
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.CardVertical / 2),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, tokens.border),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                    .padding(
                        start = RoundSyncSpacing.CardHorizontal,
                        top = 10.dp,
                        end = 4.dp,
                        bottom = 12.dp,
                    ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RemoteIconTile(iconRes = row.remoteIconRes)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = row.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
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
            Spacer(Modifier.height(8.dp))
            TaskPathColumns(row)
        }
    }
}

@Composable
private fun RemoteIconTile(iconRes: Int) {
    val tokens = RoundSyncTokens.colors
    Box(
        modifier =
            Modifier
                .size(44.dp)
                .clip(MaterialTheme.shapes.small)
                .background(tokens.softAccent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tokens.onSoftAccent,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun TaskPathColumns(row: TaskRowUi) {
    val fromLabel = stringResource(row.fromLabelRes)
    val toLabel = stringResource(row.toLabelRes)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 56.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TaskPathRow(
            label = fromLabel,
            remoteId = row.fromId,
            path = row.fromPath,
        )
        TaskPathRow(
            label = toLabel,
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.widthIn(min = 44.dp),
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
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
