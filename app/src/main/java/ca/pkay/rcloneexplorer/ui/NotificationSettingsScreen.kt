package ca.pkay.rcloneexplorer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

@Composable
internal fun NotificationSettingsScreen(
    snapshot: SettingsSnapshot,
    showUpdateGroup: Boolean,
    onAppUpdatesChange: (Boolean) -> Unit,
    onNotificationReportsChange: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
) {
    SettingsPage {
        if (showUpdateGroup) {
            SettingsSection(title = stringResource(R.string.preference_category_header_updates)) {
                SettingsToggleRow(
                    title = stringResource(R.string.app_update_title),
                    summary = stringResource(R.string.app_updates_notifications),
                    checked = snapshot.appUpdates,
                    onCheckedChange = onAppUpdatesChange,
                )
            }
        }
        SettingsSection(title = stringResource(R.string.preference_category_header_reports)) {
            SettingsToggleRow(
                title = stringResource(R.string.agent3_notification_reports_title),
                summary = stringResource(R.string.notification_reports),
                checked = snapshot.appNotificationReports,
                onCheckedChange = onNotificationReportsChange,
            )
            SettingsDivider()
            SettingsButtonRow(
                title = stringResource(R.string.open_notification_settings_title),
                summary = stringResource(R.string.open_notification_settings_summary),
                buttonText = stringResource(R.string.open_notification_settings_button),
                onClick = onOpenNotificationSettings,
            )
        }
    }
}
