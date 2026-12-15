package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.optionIndex
import ca.pkay.rcloneexplorer.Settings.parseThumbnailSize
import ca.pkay.rcloneexplorer.Settings.thumbnailSizeMb
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

@Composable
internal fun GeneralSettingsScreen(
    snapshot: SettingsSnapshot,
    languageLabel: String,
    protocolOptions: List<String>,
    onShowThumbnailsChange: (Boolean) -> Unit,
    onThumbnailSizeChange: (Long) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onUseProxyChange: (Boolean) -> Unit,
    onProxyProtocolChange: (String) -> Unit,
    onProxyHostChange: (String) -> Unit,
    onProxyPortChange: (Int) -> Unit,
    onProxyUsernameChange: (String) -> Unit,
    onProxyPasswordChange: (String) -> Unit,
    onAppShortcutsClick: () -> Unit,
    onLanguageClick: () -> Unit,
) {
    var showSizeDialog by remember { mutableStateOf(false) }
    var proxyHost by remember { mutableStateOf(snapshot.proxyHost) }
    var proxyPort by remember { mutableStateOf(snapshot.proxyPort.toString()) }
    var proxyUsername by remember { mutableStateOf(snapshot.proxyUsername) }
    var proxyPassword by remember { mutableStateOf(snapshot.proxyPassword) }

    SettingsPage {
        SettingsSection(title = stringResource(R.string.settings_header_general)) {
            SettingsActionRow(
                title = stringResource(R.string.app_shortcuts_settings),
                summary = stringResource(R.string.agent3_app_shortcuts_summary),
                onClick = onAppShortcutsClick,
            )
            SettingsActionRow(
                title = stringResource(R.string.pref_locale),
                summary = languageLabel,
                onClick = onLanguageClick,
            )
        }

        SettingsSection(title = stringResource(R.string.preference_category_header_thumbnails)) {
            SettingsToggleRow(
                title = stringResource(R.string.show_thumbnails),
                summary = null,
                checked = snapshot.showThumbnails,
                onCheckedChange = onShowThumbnailsChange,
            )
            SettingsActionRow(
                title = stringResource(R.string.pref_thumbnails_size_title),
                summary =
                    stringResource(
                        R.string.pref_thumbnails_size_summary,
                        thumbnailSizeMb(snapshot.thumbnailSizeLimit),
                    ),
                onClick = { if (snapshot.showThumbnails) showSizeDialog = true },
            )
        }

        SettingsSection(
            title = stringResource(R.string.preference_category_header_background_work),
        ) {
            SettingsToggleRow(
                title = stringResource(R.string.transfer_only_on_wifi),
                summary = stringResource(R.string.transfer_only_on_wifi_summary),
                checked = snapshot.wifiOnlyTransfers,
                onCheckedChange = onWifiOnlyChange,
            )
        }

        SettingsSection(title = stringResource(R.string.preference_category_header_proxy)) {
            SettingsToggleRow(
                title = stringResource(R.string.pref_use_proxy_title),
                summary = stringResource(R.string.pref_use_proxy_summary),
                checked = snapshot.useProxy,
                onCheckedChange = onUseProxyChange,
            )
            SettingsDropdownRow(
                label = stringResource(R.string.pref_proxy_protocol),
                options = protocolOptions,
                selectedIndex = optionIndex(protocolOptions, snapshot.proxyProtocol),
                onSelect = { index ->
                    protocolOptions.getOrNull(index)?.let(onProxyProtocolChange)
                },
            )
            SettingsOutlinedTextField(
                label = stringResource(R.string.pref_proxy_host),
                value = proxyHost,
                enabled = snapshot.useProxy,
                onValueChange = {
                    proxyHost = it
                    onProxyHostChange(it)
                },
            )
            SettingsOutlinedTextField(
                label = stringResource(R.string.pref_proxy_port),
                value = proxyPort,
                enabled = snapshot.useProxy,
                keyboardType = KeyboardType.Number,
                onValueChange = { value ->
                    proxyPort = value
                    value.toIntOrNull()?.let(onProxyPortChange)
                },
            )
            SettingsOutlinedTextField(
                label = stringResource(R.string.pref_proxy_user),
                value = proxyUsername,
                enabled = snapshot.useProxy,
                onValueChange = {
                    proxyUsername = it
                    onProxyUsernameChange(it)
                },
            )
            SettingsOutlinedTextField(
                label = stringResource(R.string.pref_proxy_password),
                value = proxyPassword,
                enabled = snapshot.useProxy,
                password = true,
                onValueChange = {
                    proxyPassword = it
                    onProxyPasswordChange(it)
                },
            )
        }
    }

    if (showSizeDialog) {
        ThumbnailSizeDialog(
            initialBytes = snapshot.thumbnailSizeLimit,
            onDismiss = { showSizeDialog = false },
            onConfirm = { bytes ->
                showSizeDialog = false
                onThumbnailSizeChange(bytes)
            },
        )
    }
}

@Composable
private fun ThumbnailSizeDialog(
    initialBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val unitLabels = stringArrayResource(R.array.filesize_selector).toList()
    var input by remember { mutableStateOf(initialBytes.toString()) }
    var unitIndex by remember { mutableIntStateOf(0) }
    var invalid by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pref_thumbnails_size_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        invalid = false
                    },
                    label = { Text(stringResource(R.string.pref_thumbnails_size_title)) },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                        ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    unitLabels.forEachIndexed { index, label ->
                        FilterChip(
                            selected = unitIndex == index,
                            onClick = { unitIndex = index },
                            label = { Text(label) },
                        )
                    }
                }
                if (invalid) {
                    Text(
                        text = stringResource(R.string.agent3_thumbnail_size_invalid),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val bytes = parseThumbnailSize(input, unitIndex)
                    if (bytes == null) {
                        invalid = true
                    } else {
                        onConfirm(bytes)
                    }
                },
            ) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
