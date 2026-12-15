package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.FileItem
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
    private const val SAVED_LOADING = "ca.pkay.rcexplorer.ShareFragment.SAVED_LOADING"
    private const val SAVED_INITIALIZED = "ca.pkay.rcexplorer.ShareFragment.SAVED_INITIALIZED"
    private const val MAX_PARCEL_SIZE = 250 * 1024
    private const val BASE_BUNDLE_OVERHEAD_BYTES = 1024
    private const val PARCEL_STRING_OVERHEAD_BYTES = 16
    private const val ITEM_FIXED_OVERHEAD_BYTES = 64

    fun save(
        outState: Bundle,
        state: ShareDestinationUiState,
        originalToolbarTitle: String?,
    ) {
        outState.putString(SAVED_PATH, state.currentPath)
        outState.putStringArrayList(SAVED_PATH_STACK, ArrayList(state.pathStack))
        outState.putBoolean(SAVED_START_AT_ROOT, state.startAtRoot)
        outState.putInt(SAVED_SORT_ORDER, state.sortOrder)
        outState.putBoolean(SAVED_LOADING, state.loading)
        outState.putBoolean(SAVED_INITIALIZED, state.initialized || state.items.isNotEmpty())
        outState.putString(SAVED_TOOLBAR_TITLE, originalToolbarTitle)
        if (fitsInParcelBudget(state.items)) {
            outState.putParcelableArrayList(SAVED_CONTENT, ArrayList(state.items))
        } else {
            outState.remove(SAVED_CONTENT)
        }
    }

    /** Estimates the Parcel size before adding items so oversized directories never serialize on the main thread. */
    private fun fitsInParcelBudget(items: List<FileItem>): Boolean {
        var total = BASE_BUNDLE_OVERHEAD_BYTES.toLong()
        for (item in items) {
            total += estimatedItemBytes(item)
            if (total > MAX_PARCEL_SIZE) return false
        }
        return true
    }

    private fun estimatedItemBytes(item: FileItem): Long {
        val remote = item.remote
        val characters =
            item.path.length +
                item.name.length +
                item.humanReadableSize.length +
                item.humanReadableModTime.length +
                item.formattedModTime.length +
                item.mimeType.length +
                (remote?.name?.length ?: 0) +
                (remote?.displayName?.length ?: 0) +
                (remote?.typeReadable?.length ?: 0)
        val stringCount = 11
        return characters * 2L +
            stringCount * PARCEL_STRING_OVERHEAD_BYTES +
            ITEM_FIXED_OVERHEAD_BYTES
    }

    @Suppress("DEPRECATION")
    fun restore(
        bundle: Bundle,
        remoteName: String,
        defaultSortOrder: Int,
        defaultStartAtRoot: Boolean,
        defaultToolbarTitle: String?,
    ): RestoredShareDestination {
        val savedPath =
            bundle.getString(SAVED_PATH) ?: ShareDestinationLogic.rootPath(remoteName)
        val path = ShareDestinationLogic.normalizePath(remoteName, savedPath)
        val hasContent = bundle.containsKey(SAVED_CONTENT)
        val items =
            if (hasContent) {
                bundle.getParcelableArrayList<FileItem>(SAVED_CONTENT).orEmpty()
            } else {
                emptyList()
            }
        val sortOrder =
            if (bundle.containsKey(SAVED_SORT_ORDER)) {
                bundle.getInt(SAVED_SORT_ORDER)
            } else {
                defaultSortOrder
            }
        val wasLoading = booleanOrDefault(bundle, SAVED_LOADING, !hasContent)
        val initialized =
            hasContent && booleanOrDefault(bundle, SAVED_INITIALIZED, items.isNotEmpty())
        return RestoredShareDestination(
            initial =
                ShareDestinationInitialState(
                    remoteName = remoteName,
                    path = path,
                    pathStack = restorePathStack(bundle, remoteName),
                    items = items,
                    sortOrder = sortOrder,
                    startAtRoot = booleanOrDefault(bundle, SAVED_START_AT_ROOT, defaultStartAtRoot),
                    loadDirectory = wasLoading || !hasContent,
                    initialized = initialized,
                ),
            toolbarTitle = bundle.getString(SAVED_TOOLBAR_TITLE) ?: defaultToolbarTitle,
        )
    }

    private fun restorePathStack(
        bundle: Bundle,
        remoteName: String,
    ): List<String>? =
        if (bundle.containsKey(SAVED_PATH_STACK)) {
            bundle
                .getStringArrayList(SAVED_PATH_STACK)
                .orEmpty()
                .map { ShareDestinationLogic.normalizePath(remoteName, it) }
        } else {
            null
        }

    private fun booleanOrDefault(
        bundle: Bundle,
        key: String,
        default: Boolean,
    ): Boolean = if (bundle.containsKey(key)) bundle.getBoolean(key) else default
}
