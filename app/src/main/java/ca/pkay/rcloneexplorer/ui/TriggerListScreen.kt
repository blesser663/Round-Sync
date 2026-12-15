package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Fragments.TriggerScreen
import ca.pkay.rcloneexplorer.Fragments.triggerScreen
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerViewModel

private const val MISSING_TASK_TITLE = "ERR: NOTFOUND"

internal data class TriggerRowUi(
    val title: String,
    val targetTitle: String,
    val enabled: Boolean,
    val isInterval: Boolean,
    val intervalLabelRes: Int?,
    val timeOfDayMinutes: Int,
    val weekdaysEnabled: List<Boolean>,
)

internal fun triggerRowUi(
    trigger: Trigger,
    taskTitles: Map<Long, String>,
): TriggerRowUi {
    val isInterval = trigger.type == Trigger.TRIGGER_TYPE_INTERVAL
    val intervalLabelRes =
        if (isInterval) {
            when (trigger.time) {
                15 -> R.string.trigger_interval_15_min
                30 -> R.string.trigger_interval_30_min
                120 -> R.string.trigger_interval_120_min
                else -> R.string.trigger_interval_60_min
            }
        } else {
            null
        }
    return TriggerRowUi(
        title = trigger.title,
        targetTitle = taskTitles[trigger.triggerTarget] ?: MISSING_TASK_TITLE,
        enabled = trigger.isEnabled,
        isInterval = isInterval,
        intervalLabelRes = intervalLabelRes,
        timeOfDayMinutes = trigger.time,
        weekdaysEnabled =
            listOf(
                Trigger.TRIGGER_DAY_MON,
                Trigger.TRIGGER_DAY_TUE,
                Trigger.TRIGGER_DAY_WED,
                Trigger.TRIGGER_DAY_THU,
                Trigger.TRIGGER_DAY_FRI,
                Trigger.TRIGGER_DAY_SAT,
                Trigger.TRIGGER_DAY_SUN,
            ).map { trigger.isEnabledAtDay(it) },
    )
}

internal sealed interface TriggerListEvent {
    data object CreateTrigger : TriggerListEvent

    data object CreateTask : TriggerListEvent

    data class Toggle(
        val trigger: Trigger,
        val enabled: Boolean,
    ) : TriggerListEvent

    data class Edit(
        val trigger: Trigger,
    ) : TriggerListEvent

    data class Copy(
        val trigger: Trigger,
    ) : TriggerListEvent

    data class Delete(
        val trigger: Trigger,
    ) : TriggerListEvent
}

@Composable
internal fun TriggerListScreen(
    state: TriggerViewModel.UiState,
    onEvent: (TriggerListEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        TriggerContent(state = state, onEvent = onEvent)
    }
}

@Composable
private fun TriggerContent(
    state: TriggerViewModel.UiState,
    onEvent: (TriggerListEvent) -> Unit,
) {
    if (state.loading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    } else {
        when (triggerScreen(state.hasTasks, state.triggers.size)) {
            TriggerScreen.NEEDS_TASK -> {
                TriggerMessage(
                    iconRes = R.drawable.ic_info_outline,
                    messageRes = R.string.no_tasks_warning,
                    actionDescriptionRes = R.string.add_task,
                    onAction = { onEvent(TriggerListEvent.CreateTask) },
                )
            }

            TriggerScreen.EMPTY -> {
                TriggerMessage(
                    messageRes = R.string.no_trigger_warning,
                    actionDescriptionRes = R.string.add_trigger,
                    onAction = { onEvent(TriggerListEvent.CreateTrigger) },
                )
            }

            TriggerScreen.LIST -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                    ) {
                        items(state.triggers, key = { it.id }) { trigger ->
                            TriggerRow(
                                row = triggerRowUi(trigger, state.taskTitles),
                                trigger = trigger,
                                onEvent = onEvent,
                            )
                        }
                    }
                    FloatingActionButton(
                        onClick = { onEvent(TriggerListEvent.CreateTrigger) },
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = stringResource(R.string.add_trigger),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TriggerMessage(
    messageRes: Int,
    actionDescriptionRes: Int,
    onAction: () -> Unit,
    iconRes: Int? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(160.dp),
                )
            }
            Text(
                text = stringResource(messageRes),
                modifier = Modifier.widthIn(max = 256.dp),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            FloatingActionButton(onClick = onAction) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(actionDescriptionRes),
                )
            }
        }
    }
}

@Composable
private fun TriggerRow(
    row: TriggerRowUi,
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(8.dp),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val stateLabel =
                    stringResource(
                        if (row.enabled) R.string.message_trigger_enabled else R.string.message_trigger_disabled,
                    )
                val actionLabel =
                    stringResource(
                        if (row.enabled) R.string.agent1_disable_trigger else R.string.agent1_enable_trigger,
                    )
                IconToggleButton(
                    checked = row.enabled,
                    onCheckedChange = { enabled ->
                        onEvent(TriggerListEvent.Toggle(trigger, enabled))
                    },
                    modifier =
                        Modifier.semantics {
                            contentDescription = actionLabel
                            stateDescription = stateLabel
                        },
                ) {
                    Icon(
                        painter =
                            painterResource(
                                if (row.enabled) {
                                    R.drawable.ic_twotone_check_circle_24
                                } else {
                                    R.drawable.ic_twotone_cancel_24
                                },
                            ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Text(
                    text = row.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TriggerOptionsMenu(
                    trigger = trigger,
                    onEvent = onEvent,
                )
            }
            Spacer(Modifier.height(4.dp))
            TriggerDetails(row = row)
        }
    }
}

@Composable
private fun TriggerDetails(row: TriggerRowUi) {
    val modifier = Modifier.padding(start = 56.dp, end = 16.dp)
    if (row.isInterval) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text(
                text = stringResource(row.intervalLabelRes ?: R.string.trigger_interval_60_min),
                style = MaterialTheme.typography.bodyMedium,
            )
            TriggerTarget(
                labelRes = R.string.trigger_task_label,
                target = row.targetTitle,
                modifier = Modifier.weight(1f),
            )
        }
    } else {
        ScheduleDetails(row = row, modifier = modifier)
    }
}

@Composable
private fun ScheduleDetails(
    row: TriggerRowUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val timeText = remember(row.timeOfDayMinutes, context) { formatTriggerTime(context, row.timeOfDayMinutes) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.trigger_time_label),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TriggerTarget(
                labelRes = R.string.trigger_task_label,
                target = row.targetTitle,
                modifier = Modifier.weight(1f),
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            val weekdays =
                listOf(
                    R.string.weekday_shorthand_mon,
                    R.string.weekday_shorthand_tue,
                    R.string.weekday_shorthand_wed,
                    R.string.weekday_shorthand_thur,
                    R.string.weekday_shorthand_fri,
                    R.string.weekday_shorthand_sat,
                    R.string.weekday_shorthand_sun,
                )
            val enabledDescription = stringResource(R.string.message_trigger_enabled)
            val disabledDescription = stringResource(R.string.message_trigger_disabled)
            weekdays.forEachIndexed { index, labelRes ->
                val enabled = row.weekdaysEnabled.getOrElse(index) { false }
                val dayState = if (enabled) enabledDescription else disabledDescription
                Text(
                    text = stringResource(labelRes),
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { stateDescription = dayState },
                    style = MaterialTheme.typography.bodyMedium,
                    textDecoration = if (enabled) null else TextDecoration.LineThrough,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun TriggerTarget(
    labelRes: Int,
    target: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = target,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TriggerOptionsMenu(
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val dismiss = { expanded = false }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.agent1_trigger_options_content_description),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismiss,
        ) {
            TriggerMenuItem(
                labelRes = R.string.edit,
                iconRes = R.drawable.ic_edit_black,
                onClick = {
                    dismiss()
                    onEvent(TriggerListEvent.Edit(trigger))
                },
            )
            TriggerMenuItem(
                labelRes = R.string.copy,
                onClick = {
                    dismiss()
                    onEvent(TriggerListEvent.Copy(trigger))
                },
            )
            TriggerMenuItem(
                labelRes = R.string.delete,
                iconRes = R.drawable.ic_delete_black,
                onClick = {
                    dismiss()
                    onEvent(TriggerListEvent.Delete(trigger))
                },
            )
        }
    }
}

@Composable
private fun TriggerMenuItem(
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
