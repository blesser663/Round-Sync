package ca.pkay.rcloneexplorer

fun TaskEditorViewModel.setTitle(value: String) = updateState { it.copy(title = value) }

fun TaskEditorViewModel.setLocalPath(value: String) = updateState { it.copy(localPath = value) }

fun TaskEditorViewModel.setDirection(value: Int) {
    if (value in 1..6) {
        updateState { it.copy(direction = value) }
    }
}

fun TaskEditorViewModel.setMd5sum(value: Boolean) = updateState { it.copy(md5sum = value) }

fun TaskEditorViewModel.setWifiOnly(value: Boolean) = updateState { it.copy(wifiOnly = value) }

fun TaskEditorViewModel.setDeleteExcluded(value: Boolean) = updateState { it.copy(deleteExcluded = value) }

fun TaskEditorViewModel.setFilterId(value: Long?) =
    updateState { state ->
        state.copy(
            filterId = value?.takeIf { id -> state.filters.any { it.id == id } },
        )
    }

fun TaskEditorViewModel.setOnFailFollowup(value: Long) = updateState { it.copy(onFailFollowup = value) }

fun TaskEditorViewModel.setOnSuccessFollowup(value: Long) = updateState { it.copy(onSuccessFollowup = value) }

fun TaskEditorViewModel.onFilterSelectedFromEditor(filterId: Long) {
    refreshFilters(selectFilterId = filterId)
}
