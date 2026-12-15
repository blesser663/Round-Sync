package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

@Composable
internal fun LoggingSettingsScreen(
    snapshot: SettingsSnapshot,
    onLogsChange: (Boolean) -> Unit,
    onSigquit: () -> Unit,
) {
    SettingsPage {
        SettingsSection(title = stringResource(R.string.preference_category_header_logging)) {
            SettingsToggleRow(
                title = stringResource(R.string.use_logs),
                summary = stringResource(R.string.use_logs_summary),
                checked = snapshot.logs,
                onCheckedChange = onLogsChange,
            )
        }
        SettingsSection(title = stringResource(R.string.preference_category_header_rclone)) {
            SettingsButtonRow(
                title = stringResource(R.string.pref_send_sigquit_title),
                summary = stringResource(R.string.pref_send_sigquit_summary),
                buttonText = stringResource(R.string.pref_send_sigquit_button),
                onClick = onSigquit,
            )
        }
    }
}
