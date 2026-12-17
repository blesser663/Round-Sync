@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.feature.explorer

import java.io.File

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
) {
    val currentDirectoryName: String
        get() = File(currentPath).name.ifEmpty { currentPath }

    val isAtRoot: Boolean
        get() = currentPath == rootPath

    val isEmpty: Boolean
        get() = entries.isEmpty()

    val hasSelection: Boolean
        get() = listingError == null && selectedPaths.isNotEmpty()

    val showConfirmFab: Boolean
        get() = listingError == null && (destinationPickerType || hasSelection)

    val showNewFolderAction: Boolean
        get() = destinationPickerType && listingError == null

    val showSelectAllAction: Boolean
        get() = !destinationPickerType && listingError == null

    val selectedEntries: List<FilePickerEntry>
        get() {
            if (listingError != null || selectedPaths.isEmpty() || entries.isEmpty()) return emptyList()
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
        if (path == state.currentPath || !isWithinRoot(state, path)) return state
        return openDirectory(state, path, lister)
    }

    fun navigateUp(
        state: FilePickerState,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
        val parent = if (state.isAtRoot) null else File(state.currentPath).parent
        return if (parent == null || !isWithinRoot(state, parent)) {
            state
        } else {
            loadDirectory(state, state.rootPath, parent, lister)
        }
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
            )
        }
        return loadDirectory(state, rootPath, rootPath, lister)
    }

    fun toggleSelection(
        state: FilePickerState,
        path: String,
    ): FilePickerState {
        if (state.destinationPickerType || state.listingError != null) return state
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
        if (state.destinationPickerType || state.listingError != null) return state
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
        val sorted = state.entries.toMutableList()
        val token = DirectoryOrganizer.sortBySelection(sorted, field, ascending)
        return state.copy(entries = sorted, sortOrder = token)
    }

    fun createFolder(
        state: FilePickerState,
        name: String,
        lister: (String) -> List<FilePickerEntry>? = { listDirectoryOrNull(it) },
    ): FilePickerState {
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
            )
        }
        val sorted = loaded.toMutableList()
        val nextSortOrder = DirectoryOrganizer.sortCurrent(sorted, state.sortOrder)
        return state.copy(
            rootPath = rootPath,
            currentPath = currentPath,
            entries = sorted,
            selectedPaths = emptyList(),
            sortOrder = nextSortOrder,
            listingError = null,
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
