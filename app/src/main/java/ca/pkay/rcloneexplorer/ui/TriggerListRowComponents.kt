package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTag
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun TriggerRow(
    row: TriggerRowUi,
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
) {
    val tokens = RoundSyncTokens.colors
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
                    .padding(start = 2.dp, top = 4.dp, end = 2.dp, bottom = 12.dp),
        ) {
            TriggerHeader(row = row, trigger = trigger, onEvent = onEvent)
            TriggerDetails(row = row)
        }
    }
}

@Composable
private fun TriggerDetails(row: TriggerRowUi) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 52.dp, end = 12.dp, top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TriggerScheduleRow(row)
        if (!row.isInterval) {
            TriggerWeekdayPillRow(weekdaysEnabled = row.weekdaysEnabled)
        }
        TriggerTarget(
            labelRes = R.string.trigger_task_label,
            target = row.targetTitle,
        )
    }
}

@Composable
private fun TriggerScheduleRow(row: TriggerRowUi) {
    val statusText =
        stringResource(
            if (row.enabled) R.string.enabled else R.string.wave8_trigger_paused,
        )
    val statusTone =
        if (row.enabled) RoundSyncStatusTone.Ok else RoundSyncStatusTone.Paused
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundSyncStatusTag(
            text = statusText,
            tone = statusTone,
        )
        if (row.isInterval) {
            TriggerIntervalSummary(
                intervalLabelRes = row.intervalLabelRes,
                modifier = Modifier.weight(1f),
            )
        } else {
            TriggerScheduleSummary(
                row = row,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TriggerIntervalSummary(
    intervalLabelRes: Int?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_round_av_timer_24),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(intervalLabelRes ?: R.string.trigger_interval_60_min),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TriggerTarget(
    labelRes: Int,
    target: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
        )
        Text(
            text = target,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (target == MISSING_TASK_TITLE) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
