package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun TriggerHeader(
    row: TriggerRowUi,
    trigger: Trigger,
    onEvent: (TriggerListEvent) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val stateLabel =
            stringResource(
                if (row.enabled) R.string.enabled else R.string.a11y_disabled,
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
                tint =
                    if (row.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        RoundSyncTokens.colors.onDisabled
                    },
            )
        }
        Text(
            text = row.title,
            modifier = Modifier.weight(1f),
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
