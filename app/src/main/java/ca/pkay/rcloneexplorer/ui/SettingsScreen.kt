package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

internal enum class SettingsIconTone {
    Primary,
    Secondary,
    Tertiary,
}

internal data class SettingsEntry(
    val destination: SettingsDestination,
    val titleRes: Int,
    val summaryRes: Int?,
    val iconRes: Int,
    val iconTone: SettingsIconTone,
)

internal val settingsAppEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.GENERAL_SETTINGS),
            titleRes = R.string.settings_header_general,
            summaryRes = R.string.generalSettingsDescription,
            iconRes = R.drawable.ic_settings,
            iconTone = SettingsIconTone.Primary,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.FILE_ACCESS_SETTINGS),
            titleRes = R.string.file_access,
            summaryRes = R.string.fileAccessSettingsDescription,
            iconRes = R.drawable.ic_file_black,
            iconTone = SettingsIconTone.Secondary,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOOK_AND_FEEL_SETTINGS),
            titleRes = R.string.look_and_feel,
            summaryRes = R.string.theminSettingsDescription,
            iconRes = R.drawable.ic_look_and_feel,
            iconTone = SettingsIconTone.Tertiary,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.NOTIFICATION_SETTINGS),
            titleRes = R.string.notifications_pref_title,
            summaryRes = R.string.notificationSettingsDescription,
            iconRes = R.drawable.ic_notifications,
            iconTone = SettingsIconTone.Primary,
        ),
        SettingsEntry(
            destination = SettingsDestination.SystemAccess,
            titleRes = R.string.wave10_settings_system_access,
            summaryRes = null,
            iconRes = R.drawable.ic_lock,
            iconTone = SettingsIconTone.Secondary,
        ),
        SettingsEntry(
            destination = SettingsDestination.Category(SettingsFragment.LOGGING_SETTINGS),
            titleRes = R.string.logging_settings_header,
            summaryRes = R.string.loggingSettingsDescription,
            iconRes = R.drawable.ic_file_alert,
            iconTone = SettingsIconTone.Tertiary,
        ),
    )

internal val settingsConfigurationEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_IMPORT),
            titleRes = R.string.import_rclone_config,
            summaryRes = R.string.importSettingsDescription,
            iconRes = R.drawable.ic_import,
            iconTone = SettingsIconTone.Secondary,
        ),
        SettingsEntry(
            destination = SettingsDestination.Backup(MainActivity.MAIN_ACTIVITY_START_EXPORT),
            titleRes = R.string.export_rclone_config,
            summaryRes = R.string.exportSettingsDescription,
            iconRes = R.drawable.ic_export,
            iconTone = SettingsIconTone.Secondary,
        ),
    )

internal val settingsAboutEntries =
    listOf(
        SettingsEntry(
            destination = SettingsDestination.About,
            titleRes = R.string.title_activity_about,
            summaryRes = null,
            iconRes = R.drawable.ic_info_outline,
            iconTone = SettingsIconTone.Primary,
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
        val isSystemAccess = entry.destination == SettingsDestination.SystemAccess
        val summary =
            if (isSystemAccess) {
                systemAccessSummary(systemAccessStatus)
            } else {
                entry.summaryRes?.let { stringResource(it) }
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
    val (containerColor, contentColor) = settingsIconColors(entry.iconTone)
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
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(containerColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(entry.iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
        }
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

@Composable
private fun settingsIconColors(tone: SettingsIconTone): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val tokens = RoundSyncTokens.colors
    return when (tone) {
        SettingsIconTone.Primary -> tokens.softAccent to tokens.onSoftAccent
        SettingsIconTone.Secondary -> scheme.surfaceVariant to tokens.secondaryText
        SettingsIconTone.Tertiary -> tokens.warningBackground to tokens.warning
    }
}
