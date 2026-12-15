package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.SettingsFragment

internal sealed interface SettingsDestination {
    data class Category(
        val category: Int,
    ) : SettingsDestination

    data class Backup(
        val action: String,
    ) : SettingsDestination
}

internal data class SettingsEntry(
    val destination: SettingsDestination,
    val titleRes: Int,
    val summaryRes: Int,
    val iconRes: Int,
    val iconDescriptionRes: Int,
    val iconBackground: Color,
)

internal val settingsEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.GENERAL_SETTINGS),
            titleRes = R.string.settings_header_general,
            summaryRes = R.string.generalSettingsDescription,
            iconRes = R.drawable.ic_settings,
            iconDescriptionRes = R.string.general_settings_icon_content_description,
            iconBackground = Color(0xFFC71414),
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.FILE_ACCESS_SETTINGS),
            titleRes = R.string.file_access,
            summaryRes = R.string.fileAccessSettingsDescription,
            iconRes = R.drawable.ic_file_black,
            iconDescriptionRes = R.string.file_access_settings_icon_content_description,
            iconBackground = Color(0xFF3584D8),
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOOK_AND_FEEL_SETTINGS),
            titleRes = R.string.look_and_feel,
            summaryRes = R.string.theminSettingsDescription,
            iconRes = R.drawable.ic_look_and_feel,
            iconDescriptionRes = R.string.look_and_feel_settings_icon_content_description,
            iconBackground = Color(0xFF43AB3B),
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.NOTIFICATION_SETTINGS),
            titleRes = R.string.notifications_pref_title,
            summaryRes = R.string.notificationSettingsDescription,
            iconRes = R.drawable.ic_notifications,
            iconDescriptionRes = R.string.notification_settings_icon_content_description,
            iconBackground = Color(0xFFE59308),
        ),
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_IMPORT),
            titleRes = R.string.import_rclone_config,
            summaryRes = R.string.importSettingsDescription,
            iconRes = R.drawable.ic_import,
            iconDescriptionRes = R.string.import_settings_icon_content_description,
            iconBackground = Color(0xFF2A9702),
        ),
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_EXPORT),
            titleRes = R.string.export_rclone_config,
            summaryRes = R.string.exportSettingsDescription,
            iconRes = R.drawable.ic_export,
            iconDescriptionRes = R.string.export_settings_icon_content_description,
            iconBackground = Color(0xFF2A9702),
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOGGING_SETTINGS),
            titleRes = R.string.logging_settings_header,
            summaryRes = R.string.loggingSettingsDescription,
            iconRes = R.drawable.ic_file_alert,
            iconDescriptionRes = R.string.logging_settings_icon_content_description,
            iconBackground = Color(0xFF32D6E5),
        ),
    )

@Composable
internal fun SettingsScreen(
    onCategorySelected: (Int) -> Unit,
    onBackupAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
        ) {
            settingsEntries.forEach { entry ->
                SettingsRow(
                    entry = entry,
                    onClick = {
                        when (val destination = entry.destination) {
                            is SettingsDestination.Category -> onCategorySelected(destination.category)
                            is SettingsDestination.Backup -> onBackupAction(destination.action)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsRow(
    entry: SettingsEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(entry.iconBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(entry.iconRes),
                contentDescription = stringResource(entry.iconDescriptionRes),
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(
                text = stringResource(entry.titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(entry.summaryRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
