package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.util.LargeParcel
import java.util.ArrayList

internal data class RestoredShareDestination(
    val initial: ShareDestinationInitialState,
    val toolbarTitle: String?,
)

internal object ShareDestinationSavedState {
    private const val SAVED_PATH = "ca.pkay.rcexplorer.ShareFragment.SAVED_PATH"
    private const val SAVED_CONTENT = "ca.pkay.rcexplorer.ShareFragment.SAVED_CONTENT"
    private const val SAVED_PATH_STACK = "ca.pkay.rcexplorer.ShareFragment.SAVED_PATH_STACK"
    private const val SAVED_START_AT_ROOT = "ca.pkay.rcexplorer.ShareFragment.SAVED_START_AT_ROOT"
    private const val SAVED_SORT_ORDER = "ca.pkay.rcexplorer.ShareFragment.SAVED_SORT_ORDER"
    private const val SAVED_TOOLBAR_TITLE = "ca.pkay.rcexplorer.ShareFragment.SAVED_TOOLBAR_TITLE"
    private const val MAX_PARCEL_SIZE = 250 * 1024

    fun save(
        outState: Bundle,
        state: ShareDestinationUiState,
        originalToolbarTitle: String?,
    ) {
        outState.putString(SAVED_PATH, state.currentPath)
        outState.putStringArrayList(SAVED_PATH_STACK, ArrayList(state.pathStack))
        outState.putBoolean(SAVED_START_AT_ROOT, state.startAtRoot)
        outState.putInt(SAVED_SORT_ORDER, state.sortOrder)
        outState.putString(SAVED_TOOLBAR_TITLE, originalToolbarTitle)
        val content = ArrayList(state.items)
        outState.putParcelableArrayList(SAVED_CONTENT, content)
        if (LargeParcel.calculateBundleSize(outState) > MAX_PARCEL_SIZE) {
            outState.remove(SAVED_CONTENT)
        }
    }

    @Suppress("DEPRECATION")
    fun restore(
        bundle: Bundle,
        remoteName: String,
        defaultSortOrder: Int,
        defaultStartAtRoot: Boolean,
        defaultToolbarTitle: String?,
    ): RestoredShareDestination {
        val path = bundle.getString(SAVED_PATH) ?: ShareDestinationLogic.rootPath(remoteName)
        val items =
            if (bundle.containsKey(SAVED_CONTENT)) {
                bundle.getParcelableArrayList<FileItem>(SAVED_CONTENT).orEmpty()
            } else {
                emptyList()
            }
        val stack =
            if (bundle.containsKey(SAVED_PATH_STACK)) {
                bundle.getStringArrayList(SAVED_PATH_STACK).orEmpty()
            } else {
                null
            }
        val startAtRoot =
            if (bundle.containsKey(SAVED_START_AT_ROOT)) {
                bundle.getBoolean(SAVED_START_AT_ROOT)
            } else {
                defaultStartAtRoot
            }
        val sortOrder =
            if (bundle.containsKey(SAVED_SORT_ORDER)) {
                bundle.getInt(SAVED_SORT_ORDER)
            } else {
                defaultSortOrder
            }
        val toolbarTitle = bundle.getString(SAVED_TOOLBAR_TITLE) ?: defaultToolbarTitle
        return RestoredShareDestination(
            initial =
                ShareDestinationInitialState(
                    remoteName = remoteName,
                    path = path,
                    pathStack = stack,
                    items = items,
                    sortOrder = sortOrder,
                    startAtRoot = startAtRoot,
                    loadDirectory = items.isEmpty(),
                ),
            toolbarTitle = toolbarTitle,
        )
    }
}
