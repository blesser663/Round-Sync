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
    actions: GeneralSettingsActions,
) {
    var showSizeDialog by remember { mutableStateOf(false) }
    SettingsPage {
        SettingsSection(title = stringResource(R.string.settings_header_general)) {
            GeneralActionsSection(languageLabel = languageLabel, actions = actions)
        }
        SettingsSection(title = stringResource(R.string.preference_category_header_thumbnails)) {
            ThumbnailSettingsSection(
                snapshot = snapshot,
                onShowThumbnailsChange = actions.onShowThumbnailsChange,
                onThumbnailSizeClick = {
                    if (snapshot.showThumbnails) showSizeDialog = true
                },
            )
        }
        SettingsSection(
            title = stringResource(R.string.preference_category_header_background_work),
        ) {
            SettingsToggleRow(
                title = stringResource(R.string.transfer_only_on_wifi),
                summary = stringResource(R.string.transfer_only_on_wifi_summary),
                checked = snapshot.wifiOnlyTransfers,
                onCheckedChange = actions.onWifiOnlyChange,
            )
        }
        SettingsSection(title = stringResource(R.string.preference_category_header_proxy)) {
            ProxySettingsSection(
                snapshot = snapshot,
                protocolOptions = protocolOptions,
                actions = actions,
            )
        }
    }
    if (showSizeDialog) {
        ThumbnailSizeDialog(
            initialBytes = snapshot.thumbnailSizeLimit,
            onDismiss = { showSizeDialog = false },
            onConfirm = { bytes ->
                showSizeDialog = false
                actions.onThumbnailSizeChange(bytes)
            },
        )
    }
}

@Composable
private fun GeneralActionsSection(
    languageLabel: String,
    actions: GeneralSettingsActions,
) {
    SettingsActionRow(
        title = stringResource(R.string.app_shortcuts_settings),
        summary = stringResource(R.string.agent3_app_shortcuts_summary),
        onClick = actions.onAppShortcutsClick,
    )
    SettingsActionRow(
        title = stringResource(R.string.pref_locale),
        summary = languageLabel,
        onClick = actions.onLanguageClick,
    )
}

@Composable
private fun ThumbnailSettingsSection(
    snapshot: SettingsSnapshot,
    onShowThumbnailsChange: (Boolean) -> Unit,
    onThumbnailSizeClick: () -> Unit,
) {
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
        onClick = onThumbnailSizeClick,
    )
}

@Composable
private fun ProxySettingsSection(
    snapshot: SettingsSnapshot,
    protocolOptions: List<String>,
    actions: GeneralSettingsActions,
) {
    var proxyHost by remember { mutableStateOf(snapshot.proxyHost) }
    var proxyPort by remember { mutableStateOf(snapshot.proxyPort.toString()) }
    var proxyUsername by remember { mutableStateOf(snapshot.proxyUsername) }
    var proxyPassword by remember { mutableStateOf(snapshot.proxyPassword) }

    ProxyModeSection(
        snapshot = snapshot,
        protocolOptions = protocolOptions,
        actions = actions,
    )
    val options = SettingsTextFieldOptions(enabled = snapshot.useProxy)
    ProxyTextField(
        labelRes = R.string.pref_proxy_host,
        value = proxyHost,
        options = options,
    ) {
        proxyHost = it
        actions.onProxyHostChange(it)
    }
    ProxyTextField(
        labelRes = R.string.pref_proxy_port,
        value = proxyPort,
        options =
            SettingsTextFieldOptions(
                enabled = snapshot.useProxy,
                keyboardType = KeyboardType.Number,
            ),
    ) {
        proxyPort = it
        it.toIntOrNull()?.let(actions.onProxyPortChange)
    }
    ProxyTextField(
        labelRes = R.string.pref_proxy_user,
        value = proxyUsername,
        options = options,
    ) {
        proxyUsername = it
        actions.onProxyUsernameChange(it)
    }
    ProxyTextField(
        labelRes = R.string.pref_proxy_password,
        value = proxyPassword,
        options = SettingsTextFieldOptions(enabled = snapshot.useProxy, password = true),
    ) {
        proxyPassword = it
        actions.onProxyPasswordChange(it)
    }
}

@Composable
private fun ProxyModeSection(
    snapshot: SettingsSnapshot,
    protocolOptions: List<String>,
    actions: GeneralSettingsActions,
) {
    SettingsToggleRow(
        title = stringResource(R.string.pref_use_proxy_title),
        summary = stringResource(R.string.pref_use_proxy_summary),
        checked = snapshot.useProxy,
        onCheckedChange = actions.onUseProxyChange,
    )
    SettingsDropdownRow(
        label = stringResource(R.string.pref_proxy_protocol),
        options = protocolOptions,
        selectedIndex = optionIndex(protocolOptions, snapshot.proxyProtocol),
        onSelect = { index ->
            protocolOptions.getOrNull(index)?.let(actions.onProxyProtocolChange)
        },
    )
}

@Composable
private fun ProxyTextField(
    labelRes: Int,
    value: String,
    options: SettingsTextFieldOptions,
    onValueChange: (String) -> Unit,
) {
    SettingsOutlinedTextField(
        label = stringResource(labelRes),
        value = value,
        onValueChange = onValueChange,
        options = options,
    )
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
            ThumbnailSizeDialogFields(
                state = ThumbnailSizeInputState(input, unitIndex, invalid),
                unitLabels = unitLabels,
                onInputChange = {
                    input = it
                    invalid = false
                },
                onUnitSelected = { unitIndex = it },
            )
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

private data class ThumbnailSizeInputState(
    val input: String,
    val unitIndex: Int,
    val invalid: Boolean,
)

@Composable
private fun ThumbnailSizeDialogFields(
    state: ThumbnailSizeInputState,
    unitLabels: List<String>,
    onInputChange: (String) -> Unit,
    onUnitSelected: (Int) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = onInputChange,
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
                    selected = state.unitIndex == index,
                    onClick = { onUnitSelected(index) },
                    label = { Text(label) },
                )
            }
        }
        if (state.invalid) {
            Text(
                text = stringResource(R.string.agent3_thumbnail_size_invalid),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
