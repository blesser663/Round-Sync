package ca.pkay.rcloneexplorer.ui

import android.net.Uri

internal data class FileAccessSettingsActions(
    val onSafEnabledChange: (Boolean) -> Unit,
    val onAddPermission: () -> Unit,
    val onRemovePermission: (Uri) -> Unit,
    val onRefreshLocalAliasesChange: (Boolean) -> Unit,
    val onOpenAllFilesSettings: () -> Unit,
    val onVcpEnabledChange: (Boolean) -> Unit,
    val onVcpDeclareLocalChange: (Boolean) -> Unit,
    val onVcpGrantAllChange: (Boolean) -> Unit,
)
