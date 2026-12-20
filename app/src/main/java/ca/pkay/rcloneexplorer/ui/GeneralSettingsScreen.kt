package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Settings.SyncedTextFieldState
import ca.pkay.rcloneexplorer.Settings.convertThumbnailSizeInput
import ca.pkay.rcloneexplorer.Settings.initialThumbnailSizeInput
import ca.pkay.rcloneexplorer.Settings.optionIndex
import ca.pkay.rcloneexplorer.Settings.parseThumbnailSize
import ca.pkay.rcloneexplorer.Settings.thumbnailSizeMb
import ca.pkay.rcloneexplorer.designsystem.RoundSyncAlertDialog
import ca.pkay.rcloneexplorer.designsystem.RoundSyncDialogButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot

private val syncedFieldStateSaver =
    listSaver<SyncedTextFieldState, Any>(
        save = {
            listOf(it.value, it.lastSnapshotValue, ArrayList(it.pendingValues))
        },
        restore = { saved ->
            SyncedTextFieldState(
                value = saved[0] as String,
                lastSnapshotValue = saved[1] as String,
                pendingValues =
                    (saved[2] as? List<*>)?.filterIsInstance<String>().orEmpty(),
            )
        },
    )

@Composable
internal fun GeneralSettingsScreen(
    snapshot: SettingsSnapshot,
    languageLabel: String,
    protocolOptions: List<String>,
    actions: GeneralSettingsActions,
) {
    var showSizeDialog by rememberSaveable { mutableStateOf(false) }
    SettingsPage {
        SettingsSection(title = stringResource(R.string.settings_header_general)) {
            GeneralActionsSection(languageLabel = languageLabel, actions = actions)
        }
        SettingsSection(title = stringResource(R.string.preference_category_header_thumbnails)) {
            ThumbnailSettingsSection(
                snapshot = snapshot,
                onShowThumbnailsChange = actions.onShowThumbnailsChange,
                onThumbnailSizeClick = { showSizeDialog = true },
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
    SettingsDivider()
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
    SettingsDivider()
    SettingsActionRow(
        title = stringResource(R.string.pref_thumbnails_size_title),
        summary =
            stringResource(
                R.string.pref_thumbnails_size_summary,
                thumbnailSizeMb(snapshot.thumbnailSizeLimit),
            ),
        onClick = onThumbnailSizeClick,
        enabled = snapshot.showThumbnails,
    )
}

@Composable
private fun ProxySettingsSection(
    snapshot: SettingsSnapshot,
    protocolOptions: List<String>,
    actions: GeneralSettingsActions,
) {
    val hostState = rememberSyncedTextFieldState(snapshot.proxyHost)
    val portState = rememberSyncedTextFieldState(snapshot.proxyPort.toString())
    val usernameState = rememberSyncedTextFieldState(snapshot.proxyUsername)
    val passwordState = rememberSyncedTextFieldState(snapshot.proxyPassword)

    ProxyModeSection(
        snapshot = snapshot,
        protocolOptions = protocolOptions,
        actions = actions,
    )
    SettingsDivider()
    val options = SettingsTextFieldOptions(enabled = snapshot.useProxy)
    ProxyTextField(
        labelRes = R.string.pref_proxy_host,
        value = hostState.value.value,
        options = options,
    ) {
        hostState.value = hostState.value.withLocalValue(it)
        actions.onProxyHostChange(it)
    }
    SettingsDivider()
    ProxyTextField(
        labelRes = R.string.pref_proxy_port,
        value = portState.value.value,
        options =
            SettingsTextFieldOptions(
                enabled = snapshot.useProxy,
                keyboardType = KeyboardType.Number,
            ),
    ) {
        portState.value = portState.value.withLocalValue(it)
        it.toIntOrNull()?.let(actions.onProxyPortChange)
    }
    SettingsDivider()
    ProxyTextField(
        labelRes = R.string.pref_proxy_user,
        value = usernameState.value.value,
        options = options,
    ) {
        usernameState.value = usernameState.value.withLocalValue(it)
        actions.onProxyUsernameChange(it)
    }
    SettingsDivider()
    ProxyTextField(
        labelRes = R.string.pref_proxy_password,
        value = passwordState.value.value,
        options = SettingsTextFieldOptions(enabled = snapshot.useProxy, password = true),
    ) {
        passwordState.value = passwordState.value.withLocalValue(it)
        actions.onProxyPasswordChange(it)
    }
}

@Composable
private fun rememberSyncedTextFieldState(snapshotValue: String): MutableState<SyncedTextFieldState> {
    val state =
        rememberSaveable(stateSaver = syncedFieldStateSaver) {
            mutableStateOf(SyncedTextFieldState(snapshotValue, snapshotValue))
        }
    LaunchedEffect(snapshotValue) {
        state.value = state.value.withSnapshotValue(snapshotValue)
    }
    return state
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
    SettingsDivider()
    SettingsDropdownRow(
        label = stringResource(R.string.pref_proxy_protocol),
        options = protocolOptions,
        selectedIndex = optionIndex(protocolOptions, snapshot.proxyProtocol),
        onSelect = { index ->
            protocolOptions.getOrNull(index)?.let(actions.onProxyProtocolChange)
        },
        enabled = snapshot.useProxy,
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
    val initialInput = initialThumbnailSizeInput(initialBytes)
    var input by rememberSaveable(initialBytes) { mutableStateOf(initialInput.value) }
    var unitIndex by rememberSaveable(initialBytes) { mutableIntStateOf(initialInput.unitIndex) }
    var invalid by rememberSaveable(initialBytes) { mutableStateOf(false) }

    RoundSyncAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pref_thumbnails_size_title),
        text = {
            ThumbnailSizeDialogFields(
                state = ThumbnailSizeInputState(input, unitIndex, invalid),
                unitLabels = unitLabels,
                onInputChange = {
                    input = it
                    invalid = false
                },
                onUnitSelected = { selectedIndex ->
                    if (selectedIndex != unitIndex) {
                        convertThumbnailSizeInput(input, unitIndex, selectedIndex)
                            ?.let { converted ->
                                input = converted
                                invalid = false
                            }
                        unitIndex = selectedIndex
                    }
                },
            )
        },
        confirmButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.select),
                onClick = {
                    val bytes = parseThumbnailSize(input, unitIndex)
                    if (bytes == null) {
                        invalid = true
                    } else {
                        onConfirm(bytes)
                    }
                },
            )
        },
        dismissButton = {
            RoundSyncDialogButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
                primary = false,
            )
        },
    )
}

private data class ThumbnailSizeInputState(
    val input: String,
    val unitIndex: Int,
    val invalid: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThumbnailSizeDialogFields(
    state: ThumbnailSizeInputState,
    unitLabels: List<String>,
    onInputChange: (String) -> Unit,
    onUnitSelected: (Int) -> Unit,
) {
    val invalidMessage = stringResource(R.string.agent3_thumbnail_size_invalid)
    Column(
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
    ) {
        OutlinedTextField(
            value = state.input,
            onValueChange = onInputChange,
            label = { Text(stringResource(R.string.pref_thumbnails_size_title)) },
            singleLine = true,
            isError = state.invalid,
            shape = MaterialTheme.shapes.small,
            supportingText =
                if (state.invalid) {
                    {
                        Text(
                            text = invalidMessage,
                            modifier =
                                Modifier.semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    error(invalidMessage)
                                },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    null
                },
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                ),
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
        ) {
            unitLabels.forEachIndexed { index, label ->
                RoundSyncFilterChip(
                    label = label,
                    selected = state.unitIndex == index,
                    onClick = { onUnitSelected(index) },
                )
            }
        }
    }
}
