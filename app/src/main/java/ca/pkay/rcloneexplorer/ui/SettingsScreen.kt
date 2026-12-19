package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.SettingsFragment
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

internal sealed interface SettingsDestination {
    data class Category(
        val category: Int,
    ) : SettingsDestination

    data class Backup(
        val action: String,
    ) : SettingsDestination

    data object SystemAccess : SettingsDestination

    data object About : SettingsDestination
}

internal sealed interface SystemAccessStatus {
    data object Loading : SystemAccessStatus

    data object AllGranted : SystemAccessStatus

    data class NeedsAttention(
        val count: Int,
    ) : SystemAccessStatus

    data object Unavailable : SystemAccessStatus

    companion object {
        fun from(
            storageGranted: Boolean,
            notificationsGranted: Boolean,
            batteryOptimizationsExempt: Boolean,
        ): SystemAccessStatus {
            val checkedPermissions =
                listOf(
                    storageGranted,
                    notificationsGranted,
                    batteryOptimizationsExempt,
                )
            val attentionCount = checkedPermissions.count { !it }
            return if (attentionCount == 0) {
                AllGranted
            } else {
                NeedsAttention(attentionCount)
            }
        }
    }
}

internal data class SettingsEntry(
    val destination: SettingsDestination,
    val titleRes: Int,
    val iconRes: Int,
)

internal val settingsAppEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.GENERAL_SETTINGS),
            titleRes = R.string.settings_header_general,
            iconRes = R.drawable.ic_wave11_settings_general,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.FILE_ACCESS_SETTINGS),
            titleRes = R.string.file_access,
            iconRes = R.drawable.ic_wave11_folder,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOOK_AND_FEEL_SETTINGS),
            titleRes = R.string.look_and_feel,
            iconRes = R.drawable.ic_wave11_look_and_feel,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.NOTIFICATION_SETTINGS),
            titleRes = R.string.notifications_pref_title,
            iconRes = R.drawable.ic_wave11_notifications,
        ),
        SettingsEntry(
            destination = SettingsDestination.SystemAccess,
            titleRes = R.string.wave10_settings_system_access,
            iconRes = R.drawable.ic_wave11_system_access,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOGGING_SETTINGS),
            titleRes = R.string.logging_settings_header,
            iconRes = R.drawable.ic_wave11_logging,
        ),
    )

internal val settingsConfigurationEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_IMPORT),
            titleRes = R.string.import_rclone_config,
            iconRes = R.drawable.ic_import,
        ),
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_EXPORT),
            titleRes = R.string.export_rclone_config,
            iconRes = R.drawable.ic_export,
        ),
    )

internal val settingsAboutEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.About,
            titleRes = R.string.title_activity_about,
            iconRes = R.drawable.ic_info_outline,
        ),
    )

internal val settingsEntries =
    settingsAppEntries + settingsConfigurationEntries + settingsAboutEntries

internal data class SettingsActions(
    val onCategorySelected: (Int) -> Unit,
    val onBackupAction: (String) -> Unit,
    val onSystemAccessSelected: () -> Unit,
    val onAboutSelected: () -> Unit,
)

@Composable
internal fun SettingsScreen(
    actions: SettingsActions,
    systemAccessStatus: SystemAccessStatus = SystemAccessStatus.Loading,
    modifier: Modifier = Modifier,
) {
    val onEntryClick: (SettingsEntry) -> Unit = { entry ->
        when (val destination = entry.destination) {
            is SettingsDestination.Category -> actions.onCategorySelected(destination.category)
            is SettingsDestination.Backup -> actions.onBackupAction(destination.action)
            SettingsDestination.SystemAccess -> actions.onSystemAccessSelected()
            SettingsDestination.About -> actions.onAboutSelected()
        }
    }
    SettingsPage(modifier = modifier) {
        SettingsSection(title = stringResource(R.string.wave10_settings_section_app)) {
            SettingsEntryGroup(
                entries = settingsAppEntries,
                systemAccessStatus = systemAccessStatus,
                onEntryClick = onEntryClick,
            )
        }
        SettingsSection(title = stringResource(R.string.wave10_settings_section_configuration)) {
            SettingsEntryGroup(
                entries = settingsConfigurationEntries,
                systemAccessStatus = systemAccessStatus,
                onEntryClick = onEntryClick,
            )
        }
        RoundSyncSectionCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            SettingsEntryGroup(
                entries = settingsAboutEntries,
                systemAccessStatus = systemAccessStatus,
                onEntryClick = onEntryClick,
            )
        }
    }
}

@Composable
private fun SettingsEntryGroup(
    entries: List<SettingsEntry>,
    systemAccessStatus: SystemAccessStatus,
    onEntryClick: (SettingsEntry) -> Unit,
) {
    entries.forEachIndexed { index, entry ->
        val summary =
            if (entry.destination == SettingsDestination.SystemAccess) {
                systemAccessSummary(systemAccessStatus)
            } else {
                null
            }
        SettingsRow(
            entry = entry,
            summary = summary,
            onClick = { onEntryClick(entry) },
        )
        if (index != entries.lastIndex) {
            SettingsDivider()
        }
    }
}

@Composable
private fun systemAccessSummary(status: SystemAccessStatus): String =
    when (status) {
        SystemAccessStatus.Loading -> {
            stringResource(R.string.wave8_permissions_loading)
        }

        SystemAccessStatus.AllGranted -> {
            stringResource(R.string.wave10_settings_system_access_all_granted)
        }

        is SystemAccessStatus.NeedsAttention -> {
            pluralStringResource(
                R.plurals.wave10_settings_system_access_attention,
                status.count,
                status.count,
            )
        }

        SystemAccessStatus.Unavailable -> {
            stringResource(R.string.wave10_settings_system_access_unavailable)
        }
    }

@Composable
private fun SettingsRow(
    entry: SettingsEntry,
    summary: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(entry.iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(RoundSyncSpacing.Medium))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(entry.titleRes),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RoundSyncTokens.colors.secondaryText,
                )
            }
        }
        Spacer(Modifier.width(RoundSyncSpacing.Small))
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            tint = RoundSyncTokens.colors.secondaryText,
            modifier = Modifier.size(20.dp),
        )
    }
}
