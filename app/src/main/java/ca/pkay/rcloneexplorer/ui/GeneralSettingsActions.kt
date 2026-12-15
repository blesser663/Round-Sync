package ca.pkay.rcloneexplorer.ui

internal data class GeneralSettingsActions(
    val onShowThumbnailsChange: (Boolean) -> Unit,
    val onThumbnailSizeChange: (Long) -> Unit,
    val onWifiOnlyChange: (Boolean) -> Unit,
    val onUseProxyChange: (Boolean) -> Unit,
    val onProxyProtocolChange: (String) -> Unit,
    val onProxyHostChange: (String) -> Unit,
    val onProxyPortChange: (Int) -> Unit,
    val onProxyUsernameChange: (String) -> Unit,
    val onProxyPasswordChange: (String) -> Unit,
    val onAppShortcutsClick: () -> Unit,
    val onLanguageClick: () -> Unit,
)
