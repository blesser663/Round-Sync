package ca.pkay.rcloneexplorer.ui

internal data class FilePickerDialogState(
    val showStorage: Boolean = false,
    val showSort: Boolean = false,
    val showNewFolder: Boolean = false,
) {
    enum class Kind {
        STORAGE,
        SORT,
        NEW_FOLDER,
    }
}
