package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.Filter

internal data class TaskEditorCallbacks(
    val onTitleChange: (String) -> Unit,
    val onRemoteSelected: (String) -> Unit,
    val onRemotePathClick: () -> Unit,
    val onLocalPathClick: () -> Unit,
    val onDirectionSelected: (Int) -> Unit,
    val onMd5sumChange: (Boolean) -> Unit,
    val onWifiOnlyChange: (Boolean) -> Unit,
    val onDeleteExcludedChange: (Boolean) -> Unit,
    val onFilterSelected: (Long?) -> Unit,
    val onCreateFilter: () -> Unit,
    val onEditFilter: (Filter) -> Unit,
    val onDeleteFilter: (Filter) -> Unit,
    val onFailFollowupSelected: (Long) -> Unit,
    val onSuccessFollowupSelected: (Long) -> Unit,
    val onReload: () -> Unit,
    val onSave: () -> Unit,
)
