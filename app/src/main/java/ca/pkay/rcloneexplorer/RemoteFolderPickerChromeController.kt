package ca.pkay.rcloneexplorer

internal enum class RemoteFolderPickerMenuAction {
    SEARCH,
    SORT,
    GO_TO,
    NEW_FOLDER,
    EXIT,
}

internal fun remoteFolderPickerMenuAction(itemId: Int): RemoteFolderPickerMenuAction? =
    when (itemId) {
        R.id.action_search -> RemoteFolderPickerMenuAction.SEARCH
        R.id.action_sort -> RemoteFolderPickerMenuAction.SORT
        R.id.action_go_to -> RemoteFolderPickerMenuAction.GO_TO
        R.id.action_new_folder -> RemoteFolderPickerMenuAction.NEW_FOLDER
        android.R.id.home -> RemoteFolderPickerMenuAction.EXIT
        else -> null
    }

internal data class RemoteFolderPickerChromeOperations(
    val hasHostActivity: () -> Boolean = { false },
    val currentHostTitle: () -> String? = { null },
    val setHostTitle: (String) -> Unit = {},
    val pickerTitle: () -> String = { "" },
    val defaultHostTitle: () -> String = { "" },
    val sortOrder: () -> Int = { 0 },
    val showSortDialog: (Int) -> Unit = {},
    val showNewFolderDialog: () -> Unit = {},
    val showGoToDialog: () -> Unit = {},
    val onSearchSelected: () -> Unit = {},
    val onNewFolderRequested: () -> Unit = {},
    val removePicker: () -> Unit = {},
)

/** Owns picker toolbar title, menu routing, dialog triggers and exit ordering. */
internal class RemoteFolderPickerChromeController(
    private val operations: RemoteFolderPickerChromeOperations,
) {
    private var originalToolbarTitle: String? = null

    fun configureToolbar() {
        if (!operations.hasHostActivity()) return
        if (originalToolbarTitle == null) {
            val currentTitle = operations.currentHostTitle()
            originalToolbarTitle =
                if (currentTitle.isNullOrBlank() || currentTitle == operations.pickerTitle()) {
                    operations.defaultHostTitle()
                } else {
                    currentTitle
                }
        }
        setTitle()
    }

    fun onStart(hasView: Boolean) {
        if (hasView) {
            setTitle()
        }
    }

    fun restoreHostTitle() {
        val title = originalToolbarTitle ?: return
        operations.setHostTitle(title)
    }

    fun exit() {
        restoreHostTitle()
        operations.removePicker()
    }

    fun onMenuItemSelected(itemId: Int): Boolean {
        val action = remoteFolderPickerMenuAction(itemId) ?: return false
        when (action) {
            RemoteFolderPickerMenuAction.SEARCH -> operations.onSearchSelected()
            RemoteFolderPickerMenuAction.SORT -> showSortDialog()
            RemoteFolderPickerMenuAction.GO_TO -> showGoToDialog()
            RemoteFolderPickerMenuAction.NEW_FOLDER -> operations.onNewFolderRequested()
            RemoteFolderPickerMenuAction.EXIT -> exit()
        }
        return true
    }

    fun showSortDialog() {
        operations.showSortDialog(operations.sortOrder())
    }

    fun showNewFolderDialog() {
        operations.showNewFolderDialog()
    }

    fun showGoToDialog() {
        operations.showGoToDialog()
    }

    private fun setTitle() {
        operations.setHostTitle(operations.pickerTitle())
    }
}
