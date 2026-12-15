package ca.pkay.rcloneexplorer.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

internal data class SafPermissionItem(
    val uri: Uri,
    val label: String,
)

@Composable
internal fun FileAccessSettingsScreen(
    snapshot: SettingsSnapshot,
    permissions: List<SafPermissionItem>,
    showAllFilesOption: Boolean,
    onSafEnabledChange: (Boolean) -> Unit,
    onAddPermission: () -> Unit,
    onRemovePermission: (Uri) -> Unit,
    onRefreshLocalAliasesChange: (Boolean) -> Unit,
    onOpenAllFilesSettings: () -> Unit,
    onVcpEnabledChange: (Boolean) -> Unit,
    onVcpDeclareLocalChange: (Boolean) -> Unit,
    onVcpGrantAllChange: (Boolean) -> Unit,
) {
    SettingsPage {
        SettingsSection(title = stringResource(R.string.pref_header_file_access)) {
            SettingsToggleRow(
                title = stringResource(R.string.pref_saf_enable),
                summary = stringResource(R.string.pref_saf_summary),
                checked = snapshot.enableSaf,
                onCheckedChange = onSafEnabledChange,
            )
            if (snapshot.enableSaf) {
                permissions.forEach { permission ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = RoundSyncSpacing.ExtraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = permission.label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onRemovePermission(permission.uri) }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription =
                                    stringResource(R.string.agent3_file_access_delete_permission),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = RoundSyncSpacing.Small),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    OutlinedButton(onClick = onAddPermission) {
                        Text(stringResource(R.string.pref_saf_add_permission))
                    }
                }
            }
            SettingsToggleRow(
                title = stringResource(R.string.pref_enable_local_alias_title),
                summary = stringResource(R.string.pref_enable_local_alias_summary),
                checked = snapshot.refreshLocalAliases,
                onCheckedChange = onRefreshLocalAliasesChange,
            )
            if (showAllFilesOption) {
                SettingsActionRow(
                    title = stringResource(R.string.pref_open_all_files_setting_label),
                    summary = stringResource(R.string.pref_open_all_files_setting_summary),
                    onClick = onOpenAllFilesSettings,
                )
            }
            SettingsToggleRow(
                title = stringResource(R.string.pref_saf_virtual_content_provider_enable),
                summary = stringResource(R.string.pref_saf_virtual_content_provider_summary),
                checked = snapshot.enableVcp,
                onCheckedChange = onVcpEnabledChange,
            )
            SettingsToggleRow(
                title = stringResource(R.string.pref_saf_vcp_local_pretend_enable),
                summary = stringResource(R.string.pref_saf_vcp_local_pretend_summary),
                checked = snapshot.vcpDeclareLocal,
                onCheckedChange = onVcpDeclareLocalChange,
            )
            SettingsToggleRow(
                title = stringResource(R.string.pref_saf_vcp_grant_all_enable),
                summary = stringResource(R.string.pref_saf_vcp_grant_all_summary),
                checked = snapshot.vcpGrantAll,
                onCheckedChange = onVcpGrantAllChange,
            )
        }
    }
}
