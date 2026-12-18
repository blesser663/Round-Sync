package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

@Composable
internal fun FileAccessSettingsScreen(
    snapshot: SettingsSnapshot,
    permissions: List<SafPermissionItem>,
    showAllFilesOption: Boolean,
    actions: FileAccessSettingsActions,
) {
    SettingsPage {
        SettingsSection(title = stringResource(R.string.pref_header_file_access)) {
            FileAccessSettingsContent(
                snapshot = snapshot,
                permissions = permissions,
                showAllFilesOption = showAllFilesOption,
                actions = actions,
            )
        }
    }
}

@Composable
private fun FileAccessSettingsContent(
    snapshot: SettingsSnapshot,
    permissions: List<SafPermissionItem>,
    showAllFilesOption: Boolean,
    actions: FileAccessSettingsActions,
) {
    SettingsToggleRow(
        title = stringResource(R.string.pref_saf_enable),
        summary = stringResource(R.string.pref_saf_summary),
        checked = snapshot.enableSaf,
        onCheckedChange = actions.onSafEnabledChange,
    )
    if (snapshot.enableSaf) {
        SettingsDivider()
        SafPermissionList(
            permissions = permissions,
            onRemovePermission = actions.onRemovePermission,
            onAddPermission = actions.onAddPermission,
        )
    }
    SettingsDivider()
    SettingsToggleRow(
        title = stringResource(R.string.pref_enable_local_alias_title),
        summary = stringResource(R.string.pref_enable_local_alias_summary),
        checked = snapshot.refreshLocalAliases,
        onCheckedChange = actions.onRefreshLocalAliasesChange,
    )
    if (showAllFilesOption) {
        SettingsDivider()
        SettingsActionRow(
            title = stringResource(R.string.pref_open_all_files_setting_label),
            summary = stringResource(R.string.pref_open_all_files_setting_summary),
            onClick = actions.onOpenAllFilesSettings,
        )
    }
    SettingsDivider()
    VcpSettingsToggles(snapshot = snapshot, actions = actions)
}

@Composable
private fun SafPermissionList(
    permissions: List<SafPermissionItem>,
    onRemovePermission: (android.net.Uri) -> Unit,
    onAddPermission: () -> Unit,
) {
    if (permissions.isEmpty()) {
        Text(
            text = stringResource(R.string.file_access_no_permissions),
            modifier = Modifier.padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    permissions.forEachIndexed { index, permission ->
        SafPermissionRow(
            permission = permission,
            onRemovePermission = onRemovePermission,
        )
        if (index != permissions.lastIndex) {
            SettingsDivider()
        }
    }
    SafAddPermissionButton(onAddPermission = onAddPermission)
}

@Composable
private fun SafPermissionRow(
    permission: SafPermissionItem,
    onRemovePermission: (android.net.Uri) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = permission.label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onRemovePermission(permission.uri) }) {
            Icon(
                painter = painterResource(R.drawable.ic_delete),
                contentDescription =
                    stringResource(
                        R.string.agent3_file_access_delete_permission_description,
                        permission.label,
                    ),
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SafAddPermissionButton(onAddPermission: () -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = RoundSyncSpacing.Small),
        horizontalArrangement = Arrangement.End,
    ) {
        OutlinedButton(
            onClick = onAddPermission,
            shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Text(
                text = stringResource(R.string.pref_saf_add_permission),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun VcpSettingsToggles(
    snapshot: SettingsSnapshot,
    actions: FileAccessSettingsActions,
) {
    SettingsToggleRow(
        title = stringResource(R.string.pref_saf_virtual_content_provider_enable),
        summary = stringResource(R.string.pref_saf_virtual_content_provider_summary),
        checked = snapshot.enableVcp,
        onCheckedChange = actions.onVcpEnabledChange,
    )
    SettingsDivider()
    SettingsToggleRow(
        title = stringResource(R.string.pref_saf_vcp_local_pretend_enable),
        summary = stringResource(R.string.pref_saf_vcp_local_pretend_summary),
        checked = snapshot.vcpDeclareLocal,
        onCheckedChange = actions.onVcpDeclareLocalChange,
    )
    SettingsDivider()
    SettingsToggleRow(
        title = stringResource(R.string.pref_saf_vcp_grant_all_enable),
        summary = stringResource(R.string.pref_saf_vcp_grant_all_summary),
        checked = snapshot.vcpGrantAll,
        onCheckedChange = actions.onVcpGrantAllChange,
    )
}
