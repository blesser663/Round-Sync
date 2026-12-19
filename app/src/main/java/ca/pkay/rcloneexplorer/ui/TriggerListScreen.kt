package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import ca.pkay.rcloneexplorer.Fragments.TriggerScreen
import ca.pkay.rcloneexplorer.Fragments.triggerScreen
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TriggerViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal const val MISSING_TASK_TITLE = "ERR: NOTFOUND"

internal data class TriggerRowUi(
    val title: String,
    val targetTitle: String,
    val enabled: Boolean,
    val isInterval: Boolean,
    val intervalLabelRes: Int?,
    val timeOfDayMinutes: Int,
    val weekdaysEnabled: List<Boolean>,
)

private val weekdayEnabledStates: List<List<Boolean>> =
    List(0x80) { mask ->
        List(7) { day -> mask and (1 shl day) != 0 }
    }

internal fun triggerRowUi(
    trigger: Trigger,
    taskTitle: String?,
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
        targetTitle = taskTitle ?: MISSING_TASK_TITLE,
        enabled = trigger.isEnabled,
        isInterval = isInterval,
        intervalLabelRes = intervalLabelRes,
        timeOfDayMinutes = trigger.time,
        weekdaysEnabled = weekdayEnabledStates[trigger.getWeekdays() and 0x7F],
    )
}

internal fun triggerRowUi(
    trigger: Trigger,
    taskTitles: Map<Long, String>,
): TriggerRowUi = triggerRowUi(trigger, taskTitles[trigger.triggerTarget])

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
        if (state.loading) {
            RoundSyncLoadingState(label = stringResource(R.string.triggers_loading))
        } else {
            when (triggerScreen(state.hasTasks, state.triggers.size)) {
                TriggerScreen.NEEDS_TASK -> {
                    TriggerMessage(
                        iconRes = R.drawable.ic_info_outline,
                        messageRes = R.string.no_tasks_warning,
                        descriptionRes = R.string.wave8_triggers_need_task_description,
                        actionDescriptionRes = R.string.add_task,
                        onAction = { onEvent(TriggerListEvent.CreateTask) },
                    )
                }

                TriggerScreen.EMPTY -> {
                    TriggerMessage(
                        iconRes = R.drawable.ic_round_av_timer_24,
                        messageRes = R.string.no_trigger_warning,
                        descriptionRes = R.string.wave8_triggers_empty_description,
                        actionDescriptionRes = R.string.add_trigger,
                        onAction = { onEvent(TriggerListEvent.CreateTrigger) },
                    )
                }

                TriggerScreen.LIST -> {
                    TriggerListContent(state = state, onEvent = onEvent)
                }
            }
        }
    }
}

@Composable
private fun TriggerListContent(
    state: TriggerViewModel.UiState,
    onEvent: (TriggerListEvent) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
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
                    PaddingValues(
                        start = RoundSyncSpacing.PageHorizontal,
                        end = RoundSyncSpacing.PageHorizontal,
                        top = 6.dp,
                        bottom = 88.dp,
                    ),
            ) {
                items(state.triggers, key = { it.id }) { trigger ->
                    val taskTitle = state.taskTitles[trigger.triggerTarget]
                    val row =
                        remember(
                            trigger.title,
                            trigger.isEnabled,
                            trigger.type,
                            trigger.time,
                            trigger.triggerTarget,
                            trigger.getWeekdays(),
                            taskTitle,
                        ) {
                            triggerRowUi(trigger, taskTitle)
                        }
                    TriggerRow(
                        row = row,
                        trigger = trigger,
                        onEvent = onEvent,
                    )
                }
            }
        }
        RoundSyncFab(
            onClick = { onEvent(TriggerListEvent.CreateTrigger) },
            contentDescription = stringResource(R.string.add_trigger),
            iconRes = R.drawable.ic_add,
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
        )
    }
}

@Composable
private fun TriggerMessage(
    messageRes: Int,
    descriptionRes: Int,
    actionDescriptionRes: Int,
    onAction: () -> Unit,
    iconRes: Int? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(messageRes),
            description = stringResource(descriptionRes),
            iconRes = iconRes,
            modifier = Modifier.verticalScroll(rememberScrollState()),
            action = {
                RoundSyncButton(
                    text = stringResource(actionDescriptionRes),
                    onClick = onAction,
                    iconRes = R.drawable.ic_add,
                )
            },
        )
    }
}

@Composable
internal fun TriggerOptionsMenu(
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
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
                contentDescription = stringResource(R.string.agent1_trigger_options_content_description),
                tint = if (expanded) tokens.onSoftAccent else tokens.secondaryText,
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
