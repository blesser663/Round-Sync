package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import ca.pkay.rcloneexplorer.util.ExplorerSorting

internal data class ShareBreadcrumb(
    val title: String,
    val path: String,
)

internal data class ShareDestinationUiState(
    val remoteName: String = "",
    val currentPath: String = "",
    val pathStack: List<String> = emptyList(),
    val breadcrumbs: List<ShareBreadcrumb> = emptyList(),
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = false,
    val initialized: Boolean = false,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val startAtRoot: Boolean = false,
)

internal data class ShareDestinationInitialState(
    val remoteName: String,
    val path: String,
    val pathStack: List<String>? = null,
    val items: List<FileItem> = emptyList(),
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val startAtRoot: Boolean = false,
    val loadDirectory: Boolean = false,
)

internal sealed interface ShareDestinationEvent {
    data object Refresh : ShareDestinationEvent

    data class DirectoryClicked(
        val path: String,
    ) : ShareDestinationEvent

    data object NavigateUp : ShareDestinationEvent

    data class BreadcrumbClicked(
        val path: String,
    ) : ShareDestinationEvent

    data object Confirm : ShareDestinationEvent

    data object Cancel : ShareDestinationEvent

    data object NewFolder : ShareDestinationEvent

    data class NewFolderNameSubmitted(
        val input: String,
    ) : ShareDestinationEvent

    data class SortSelected(
        val sortById: Int,
        val sortOrderId: Int,
    ) : ShareDestinationEvent

    data class GoToRoot(
        val isSetAsDefault: Boolean,
    ) : ShareDestinationEvent

    data class GoToHome(
        val isSetAsDefault: Boolean,
    ) : ShareDestinationEvent
}

internal sealed interface ShareDestinationEffect {
    data object CancelListing : ShareDestinationEffect

    data class LoadDirectory(
        val remoteName: String,
        val path: String,
        val startAtRoot: Boolean,
        val silent: Boolean = false,
    ) : ShareDestinationEffect

    data class DestinationSelected(
        val path: String,
    ) : ShareDestinationEffect

    data object Finish : ShareDestinationEffect

    data object ShowDirectoryError : ShareDestinationEffect

    data class MakeDirectory(
        val newPath: String,
        val pathWhenStarted: String,
    ) : ShareDestinationEffect

    data object ShowNewFolderDialog : ShareDestinationEffect

    data class SaveGoToPreference(
        val startAtRoot: Boolean,
        val isSetAsDefault: Boolean,
    ) : ShareDestinationEffect

    data class SaveSortOrder(
        val sortOrder: Int,
    ) : ShareDestinationEffect
}

/** Pure Share destination navigation, breadcrumb and sorting rules shared with unit tests. */
internal object ShareDestinationLogic {
    fun rootPath(remoteName: String): String = "//$remoteName"

    fun freshInitialState(
        remoteName: String,
        isSftp: Boolean,
        goToDefaultSet: Boolean,
        sortOrder: Int,
        startAtRoot: Boolean,
    ): ShareDestinationInitialState {
        val waitForGoToChoice = isSftp && !goToDefaultSet
        return ShareDestinationInitialState(
            remoteName = remoteName,
            path = rootPath(remoteName),
            sortOrder = sortOrder,
            startAtRoot = startAtRoot,
            loadDirectory = !waitForGoToChoice,
        )
    }

    fun buildPathStack(
        remoteName: String,
        path: String,
    ): List<String> {
        val root = rootPath(remoteName)
        val prefix = "$root/"
        val stack = mutableListOf<String>()
        if (path.startsWith(prefix)) {
            val segments = path.removePrefix(prefix).split('/').filter { it.isNotEmpty() }
            if (segments.isNotEmpty()) {
                stack.add(root)
                var current = root
                for (index in 0 until segments.size - 1) {
                    current = "$current/${segments[index]}"
                    stack.add(current)
                }
            }
        }
        return stack
    }

    fun breadcrumbs(
        remoteName: String,
        path: String,
    ): List<ShareBreadcrumb> {
        val root = rootPath(remoteName)
        val crumbs = mutableListOf(ShareBreadcrumb(remoteName, root))
        val prefix = "$root/"
        if (!path.startsWith(prefix)) return crumbs
        var current = root
        for (segment in path.removePrefix(prefix).split('/')) {
            if (segment.isEmpty()) continue
            current = "$current/$segment"
            crumbs.add(ShareBreadcrumb(segment, current))
        }
        return crumbs
    }

    fun newFolderPath(
        remoteName: String,
        currentPath: String,
        input: String,
    ): String? {
        if (input.trim().isEmpty()) return null
        return if (currentPath == rootPath(remoteName)) input else "$currentPath/$input"
    }

    fun <T : ExplorerItem> sortByLegacyToken(
        items: List<T>,
        sortOrder: Int,
    ): Pair<List<T>, Int> {
        val sorted = items.toMutableList()
        val updatedToken = DirectoryOrganizer.sortCurrent(sorted, sortOrder)
        return sorted to updatedToken
    }

    fun <T : ExplorerItem> sortByDialogSelection(
        items: List<T>,
        sortById: Int,
        sortOrderId: Int,
    ): Pair<List<T>, Int?> {
        val sorted = items.toMutableList()
        val updatedToken = ExplorerSorting.sortByDialogSelection(sorted, sortById, sortOrderId)
        return sorted to updatedToken
    }
}
