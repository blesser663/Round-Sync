package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Dialogs.DialogButtons
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard

@Composable
internal fun RemotePropertiesContent(
    state: RemotePropertiesUiState,
    onReloadStorage: () -> Unit,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.remote_properties_remote_name),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                SelectionContainer {
                    Text(
                        text = state.remoteName,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        ClickableRemoteSection(
            label = stringResource(R.string.remote_properties_storage_usage),
            value = state.storageText ?: stringResource(R.string.tap_to_calculate),
            onClick = onReloadStorage,
        )
        if (state.showAuthorization) {
            ClickableRemoteSection(
                label = stringResource(R.string.remote_properties_authorization),
                value = stringResource(R.string.remote_properties_authorize_tap),
                onClick = onReconnect,
            )
        }
        DialogButtons(
            negativeText = null,
            positiveText = stringResource(R.string.ok),
            onNegative = {},
            onPositive = onDismiss,
        )
    }
}

@Composable
private fun ClickableRemoteSection(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button, onClick = onClick),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
