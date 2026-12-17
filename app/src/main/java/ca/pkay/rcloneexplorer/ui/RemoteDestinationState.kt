package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerLogic
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder

internal data class RemoteDestinationUiState(
    val remoteName: String = "",
    val currentPath: String = "",
    val pathStack: List<String> = emptyList(),
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = false,
    val previousDirLabel: String? = null,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val startAtRoot: Boolean = false,
    val initialized: Boolean = false,
)

internal data class RemoteDestinationInitialState(
    val remoteName: String,
    val path: String,
    val items: List<FileItem> = emptyList(),
    val previousDirLabel: String? = null,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val startAtRoot: Boolean = false,
    val loadDirectory: Boolean = false,
)

internal sealed interface RemoteDestinationEvent {
    data object Refresh : RemoteDestinationEvent

    data class DirectoryClicked(
        val path: String,
    ) : RemoteDestinationEvent

    data object NavigateUp : RemoteDestinationEvent

    data object Confirm : RemoteDestinationEvent

    data object Cancel : RemoteDestinationEvent

    data object NewFolder : RemoteDestinationEvent

    data class GoToRoot(
        val isSetAsDefault: Boolean,
    ) : RemoteDestinationEvent

    data class GoToHome(
        val isSetAsDefault: Boolean,
    ) : RemoteDestinationEvent
}

internal sealed interface RemoteDestinationEffect {
    data object CancelListing : RemoteDestinationEffect

    data class LoadDirectory(
        val remoteName: String,
        val path: String,
        val startAtRoot: Boolean,
        val silent: Boolean = false,
    ) : RemoteDestinationEffect

    data class DestinationSelected(
        val path: String,
        val startAtRoot: Boolean = false,
    ) : RemoteDestinationEffect

    data object Dismiss : RemoteDestinationEffect

    data object ShowDirectoryError : RemoteDestinationEffect

    data class MakeDirectory(
        val newPath: String,
        val pathWhenStarted: String,
        val startAtRoot: Boolean = false,
    ) : RemoteDestinationEffect

    data object ShowNewFolderDialog : RemoteDestinationEffect

    data class SaveGoToPreference(
        val startAtRoot: Boolean,
        val isSetAsDefault: Boolean,
    ) : RemoteDestinationEffect
}

/** Pure destination navigation and sorting rules shared with unit tests. */
internal object RemoteDestinationLogic {
    fun rootPath(remoteName: String): String = "//$remoteName"

    fun displayPath(path: String): String = if (path.startsWith("//")) path.substring(2) else path

    fun buildPathStack(
        remoteName: String,
        path: String,
    ): List<String> {
        val root = rootPath(remoteName)
        val prefix = "$root/"
        if (!path.startsWith(prefix)) return emptyList()
        val segments = path.removePrefix(prefix).split('/').filter { it.isNotEmpty() }
        return if (segments.isEmpty()) {
            emptyList()
        } else {
            val stack = mutableListOf(root)
            var current = root
            for (index in 0 until segments.size - 1) {
                current = "$current/${segments[index]}"
                stack.add(current)
            }
            stack
        }
    }

    fun previousLabelForDirectory(currentPath: String): String? = displayPath(currentPath).takeIf { it.isNotBlank() }

    fun accessibleText(
        fullText: String,
        displayText: String,
    ): String? = fullText.takeIf { it != displayText }

    fun previousLabel(pathStack: List<String>): String? =
        pathStack.lastOrNull()?.let(::displayPath)?.takeIf { it.isNotBlank() }

    fun newFolderPath(
        remoteName: String,
        currentPath: String,
        input: String,
        startAtRoot: Boolean = false,
    ): String? {
        if (input.trim().isEmpty()) return null
        return if (currentPath == rootPath(remoteName)) {
            if (startAtRoot) "/$input" else input
        } else {
            "$currentPath/$input"
        }
    }

    fun <T : ExplorerItem> sort(
        items: List<T>,
        sortOrder: Int,
    ): List<T> {
        val sorted = items.toMutableList()
        DirectoryOrganizer.sortBySelection(
            sorted,
            FilePickerLogic.sortFieldFor(sortOrder),
            FilePickerLogic.isAscending(sortOrder),
        )
        return sorted
    }
}
