package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

private val weekdayLabels =
    listOf(
        R.string.weekday_shorthand_mon to R.string.monday,
        R.string.weekday_shorthand_tue to R.string.tuesday,
        R.string.weekday_shorthand_wed to R.string.wednesday,
        R.string.weekday_shorthand_thur to R.string.thursday,
        R.string.weekday_shorthand_fri to R.string.friday,
        R.string.weekday_shorthand_sat to R.string.saturday,
        R.string.weekday_shorthand_sun to R.string.sunday,
    )

@Composable
internal fun TriggerHeader(
    row: TriggerRowUi,
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
) {
    val stateLabel =
        stringResource(
            if (row.enabled) R.string.enabled else R.string.a11y_disabled,
        )
    val actionLabel =
        stringResource(
            if (row.enabled) R.string.agent1_disable_trigger else R.string.agent1_enable_trigger,
        )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriggerToggleButton(
            enabled = row.enabled,
            actionLabel = actionLabel,
            stateLabel = stateLabel,
            onCheckedChange = { enabled -> onEvent(TriggerListEvent.Toggle(trigger, enabled)) },
        )
        Text(
            text = row.title,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TriggerOptionsMenu(
            trigger = trigger,
            onEvent = onEvent,
        )
    }
}

@Composable
private fun TriggerToggleButton(
    enabled: Boolean,
    actionLabel: String,
    stateLabel: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    val tokens = RoundSyncTokens.colors
    IconToggleButton(
        checked = enabled,
        onCheckedChange = onCheckedChange,
        modifier =
            Modifier.semantics {
                contentDescription = actionLabel
                stateDescription = stateLabel
            },
    ) {
        Icon(
            painter =
                painterResource(
                    if (enabled) {
                        R.drawable.ic_twotone_check_circle_24
                    } else {
                        R.drawable.ic_twotone_cancel_24
                    },
                ),
            contentDescription = null,
            tint =
                if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    tokens.onDisabled
                },
        )
    }
}

@Composable
internal fun TriggerScheduleSummary(
    row: TriggerRowUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val timeText =
        remember(row.timeOfDayMinutes, context) {
            formatTriggerTime(context, row.timeOfDayMinutes)
        }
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
            text = timeText,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = weekdaySummary(row.weekdaysEnabled),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = RoundSyncTokens.colors.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun weekdaySummary(weekdaysEnabled: List<Boolean>): String {
    val labels = weekdayLabels.map { stringResource(it.first) }
    val enabledLabels =
        labels.filterIndexed { index, _ ->
            weekdaysEnabled.getOrElse(index) { false }
        }
    return when {
        enabledLabels.isEmpty() -> stringResource(R.string.wave8_trigger_no_weekdays)
        enabledLabels.size == labels.size -> stringResource(R.string.wave8_trigger_every_day)
        enabledLabels == labels.take(5) -> stringResource(R.string.wave8_trigger_weekdays_only)
        enabledLabels == labels.drop(5) -> stringResource(R.string.wave8_trigger_weekends)
        else -> enabledLabels.joinToString(", ")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TriggerWeekdayPillRow(weekdaysEnabled: List<Boolean>) {
    val enabledDescription = stringResource(R.string.enabled)
    val disabledDescription = stringResource(R.string.a11y_disabled)
    val tokens = RoundSyncTokens.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        weekdayLabels.forEachIndexed { index, (labelRes, dayNameRes) ->
            val enabled = weekdaysEnabled.getOrElse(index) { false }
            val dayState = if (enabled) enabledDescription else disabledDescription
            val dayName = stringResource(dayNameRes)
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (enabled) {
                                tokens.softAccent
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ).clearAndSetSemantics {
                            contentDescription = dayName
                            stateDescription = dayState
                        }.padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (enabled) {
                            tokens.onSoftAccent
                        } else {
                            RoundSyncTokens.colors.secondaryText
                        },
                    maxLines = 1,
                    textDecoration = if (enabled) null else TextDecoration.LineThrough,
                )
            }
        }
    }
}
