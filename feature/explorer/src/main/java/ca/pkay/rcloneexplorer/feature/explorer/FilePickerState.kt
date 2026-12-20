@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.feature.explorer

import java.io.File
import java.io.IOException

/** Immutable representation of one local directory entry shown by the file picker. */
data class FilePickerEntry(
    override val name: String,
    val path: String,
    override val size: Long,
    override val modTime: Long,
    override val isDir: Boolean,
) : ExplorerItem

data class FilePickerBreadcrumb(
    val title: String,
    val path: String,
    val isRoot: Boolean,
)

enum class FilePickerListingError {
    STORAGE_UNAVAILABLE,
}

/** Visible failure state for a directory that could not be listed. */
data class FilePickerError(
    val path: String,
)

/** Sorted directory snapshot produced off the main thread. */
data class FilePickerListing(
    val entries: List<FilePickerEntry>,
    val sortOrder: Int,
)

class FilePickerDirectoryUnavailableException(
    val path: String,
    cause: Throwable? = null,
) : IOException("Directory unavailable: $path", cause)

/** Immutable UiState owned by the file picker ViewModel and rendered by Compose. */
data class FilePickerState(
    val rootPath: String = "",
    val currentPath: String = "",
    val storageRoots: List<String> = emptyList(),
    val entries: List<FilePickerEntry> = emptyList(),
    val selectedPaths: List<String> = emptyList(),
    val destinationPickerType: Boolean = false,
    val sortOrder: Int = SortOrder.ALPHA_ASCENDING,
    val listingError: FilePickerListingError? = null,
    val isLoading: Boolean = false,
    val error: FilePickerError? = null,
) {
    val currentDirectoryName: String
        get() = File(currentPath).name.ifEmpty { currentPath }

    val isAtRoot: Boolean
        get() = currentPath == rootPath

    val isEmpty: Boolean
        get() = entries.isEmpty()

    /** True when the directory is loaded and interactive actions are allowed. */
    val actionsEnabled: Boolean
        get() = !isLoading && listingError == null && error == null

    val hasSelection: Boolean
        get() = actionsEnabled && selectedPaths.isNotEmpty()

    val showConfirmFab: Boolean
        get() = actionsEnabled && (destinationPickerType || hasSelection)

    val showNewFolderAction: Boolean
        get() = actionsEnabled && destinationPickerType

    val showSelectAllAction: Boolean
        get() = actionsEnabled && !destinationPickerType

    val selectedEntries: List<FilePickerEntry>
        get() {
            if (!actionsEnabled || selectedPaths.isEmpty() || entries.isEmpty()) return emptyList()
            val byPath = entries.associateBy { it.path }
            val selected = ArrayList<FilePickerEntry>(selectedPaths.size)
            for (path in selectedPaths) {
                byPath[path]?.let(selected::add)
            }
            return selected
        }

    val breadcrumbs: List<FilePickerBreadcrumb>
        get() = FilePickerLogic.breadcrumbs(this)
}

/** Pure file picker business rules, independent of Android framework classes. */
object FilePickerLogic {
    fun initialState(
        state: FilePickerState,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState = loadDirectory(state, state.rootPath, state.currentPath, lister)

    fun listDirectory(path: String): List<FilePickerEntry> = listDirectoryOrNull(path).orEmpty()

    fun listDirectoryOrNull(path: String): List<FilePickerEntry>? {
        val children = File(path).listFiles() ?: return null
        return children.map { file ->
            FilePickerEntry(
                name = file.name,
                path = file.path,
                size = file.length(),
                modTime = file.lastModified(),
                isDir = file.isDirectory,
            )
        }
    }

    fun sortListing(
        entries: List<FilePickerEntry>,
        sortOrder: Int,
    ): FilePickerListing {
        val sorted = entries.toMutableList()
        // The picker keeps the selected sort token stable. DirectoryOrganizer.sortCurrent
        // intentionally toggles date/size tokens for legacy explorer navigation, so derive
        // the canonical token from the field and direction the dialog reads instead.
        val canonicalSortOrder =
            DirectoryOrganizer.sortBySelection(
                sorted,
                sortFieldFor(sortOrder),
                isAscending(sortOrder),
            )
        return FilePickerListing(sorted, canonicalSortOrder)
    }

    fun sortListingBySelection(
        entries: List<FilePickerEntry>,
        field: SortField,
        ascending: Boolean,
    ): FilePickerListing {
        val sorted = entries.toMutableList()
        val sortOrder = DirectoryOrganizer.sortBySelection(sorted, field, ascending)
        return FilePickerListing(sorted, sortOrder)
    }

    fun sortOrderFor(
        field: SortField,
        ascending: Boolean,
    ): Int =
        when (field) {
            SortField.NAME -> {
                if (ascending) SortOrder.ALPHA_ASCENDING else SortOrder.ALPHA_DESCENDING
            }

            SortField.DATE -> {
                if (ascending) SortOrder.MOD_TIME_ASCENDING else SortOrder.MOD_TIME_DESCENDING
            }

            SortField.SIZE -> {
                if (ascending) SortOrder.SIZE_ASCENDING else SortOrder.SIZE_DESCENDING
            }
        }

    fun beginDirectoryLoad(
        state: FilePickerState,
        rootPath: String = state.rootPath,
        currentPath: String = state.currentPath,
    ): FilePickerState =
        state.copy(
            rootPath = rootPath,
            currentPath = currentPath,
            entries = emptyList(),
            selectedPaths = emptyList(),
            listingError = null,
            isLoading = true,
            error = null,
        )

    fun navigationTarget(
        state: FilePickerState,
        path: String,
    ): String? {
        if (path == state.currentPath || !isWithinRoot(state, path)) return null
        return path
    }

    fun parentPath(state: FilePickerState): String? {
        val parent = if (state.isAtRoot) null else File(state.currentPath).parent
        return if (parent == null || !isWithinRoot(state, parent)) null else parent
    }

    fun openDirectory(
        state: FilePickerState,
        path: String,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState = loadDirectory(state, state.rootPath, path, lister)

    fun navigateTo(
        state: FilePickerState,
        path: String,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
        val target = navigationTarget(state, path) ?: return state
        return openDirectory(state, target, lister)
    }

    fun navigateUp(
        state: FilePickerState,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
        val parent = parentPath(state) ?: return state
        return loadDirectory(state, state.rootPath, parent, lister)
    }

    fun switchStorage(
        state: FilePickerState,
        rootPath: String,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
        if (!File(rootPath).canRead()) {
            return state.copy(
                rootPath = rootPath,
                currentPath = rootPath,
                entries = emptyList(),
                selectedPaths = emptyList(),
                listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                isLoading = false,
                error = FilePickerError(rootPath),
            )
        }
        return loadDirectory(state, rootPath, rootPath, lister)
    }

    fun toggleSelection(
        state: FilePickerState,
        path: String,
    ): FilePickerState {
        if (state.destinationPickerType || !state.actionsEnabled) return state
        val index = state.selectedPaths.indexOf(path)
        val selected =
            if (index >= 0) {
                state.selectedPaths.toMutableList().apply { removeAt(index) }
            } else {
                state.selectedPaths + path
            }
        return state.copy(selectedPaths = selected)
    }

    fun toggleSelectAll(state: FilePickerState): FilePickerState {
        if (state.destinationPickerType || !state.actionsEnabled) return state
        val selected =
            if (state.selectedPaths.isEmpty()) {
                state.entries.map { it.path }
            } else {
                emptyList()
            }
        return state.copy(selectedPaths = selected)
    }

    fun sortBySelection(
        state: FilePickerState,
        field: SortField,
        ascending: Boolean,
    ): FilePickerState {
        if (!state.actionsEnabled) return state
        val sorted = state.entries.toMutableList()
        val token = DirectoryOrganizer.sortBySelection(sorted, field, ascending)
        return state.copy(entries = sorted, sortOrder = token)
    }

    fun createFolder(
        state: FilePickerState,
        name: String,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
        if (!state.actionsEnabled) return state
        val directory = File(state.currentPath + "/" + name)
        return if (name.trim().isEmpty() || !directory.mkdir()) {
            state
        } else {
            loadDirectory(state, state.rootPath, state.currentPath, lister)
        }
    }

    fun sortFieldFor(sortOrder: Int): SortField =
        when (sortOrder) {
            SortOrder.MOD_TIME_DESCENDING,
            SortOrder.MOD_TIME_ASCENDING,
            -> SortField.DATE

            SortOrder.SIZE_DESCENDING,
            SortOrder.SIZE_ASCENDING,
            -> SortField.SIZE

            else -> SortField.NAME
        }

    fun isAscending(sortOrder: Int): Boolean =
        sortOrder == SortOrder.ALPHA_ASCENDING ||
            sortOrder == SortOrder.MOD_TIME_ASCENDING ||
            sortOrder == SortOrder.SIZE_ASCENDING

    fun selectedEntryPaths(state: FilePickerState): List<String> = state.selectedEntries.map { it.path }

    fun breadcrumbs(state: FilePickerState): List<FilePickerBreadcrumb> {
        if (state.rootPath.isEmpty()) return emptyList()
        val root = File(state.rootPath).absoluteFile
        val current = File(state.currentPath).absoluteFile
        val rootPath = root.path.trimEnd('/')
        val currentPath = current.path.trimEnd('/')
        val rootTitle = root.name.ifEmpty { "/" }
        val crumbs = mutableListOf(FilePickerBreadcrumb(rootTitle, rootPath, isRoot = true))
        if (currentPath.startsWith(rootPath) && currentPath.length > rootPath.length) {
            val relative = currentPath.substring(rootPath.length).trimStart('/')
            var accumulated = rootPath
            for (segment in relative.split('/')) {
                if (segment.isEmpty()) continue
                accumulated = "$accumulated/$segment"
                crumbs.add(FilePickerBreadcrumb(segment, accumulated, isRoot = false))
            }
        } else if (currentPath != rootPath) {
            crumbs.add(
                FilePickerBreadcrumb(
                    title = current.name.ifEmpty { currentPath },
                    path = currentPath,
                    isRoot = false,
                ),
            )
        }
        return crumbs
    }

    private fun loadDirectory(
        state: FilePickerState,
        rootPath: String,
        currentPath: String,
        lister: (String) -> List<FilePickerEntry>?,
    ): FilePickerState {
        val loaded = lister(currentPath)
        if (loaded == null) {
            return state.copy(
                rootPath = rootPath,
                currentPath = currentPath,
                entries = emptyList(),
                selectedPaths = emptyList(),
                listingError = FilePickerListingError.STORAGE_UNAVAILABLE,
                isLoading = false,
                error = FilePickerError(currentPath),
            )
        }
        val listing = sortListing(loaded, state.sortOrder)
        return state.copy(
            rootPath = rootPath,
            currentPath = currentPath,
            entries = listing.entries,
            selectedPaths = emptyList(),
            sortOrder = listing.sortOrder,
            listingError = null,
            isLoading = false,
            error = null,
        )
    }

    private fun isWithinRoot(
        state: FilePickerState,
        path: String,
    ): Boolean {
        if (state.rootPath.isEmpty()) return true
        val root = File(state.rootPath).absoluteFile.path.trimEnd('/')
        val target = File(path).absoluteFile.path.trimEnd('/')
        return target == root || target.startsWith("$root/")
    }
}
