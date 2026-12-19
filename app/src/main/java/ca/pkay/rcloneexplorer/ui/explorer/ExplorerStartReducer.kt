package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerLogic
import ca.pkay.rcloneexplorer.ui.ExplorerRestoredState
import ca.pkay.rcloneexplorer.ui.ExplorerStartState
import ca.pkay.rcloneexplorer.ui.ExplorerUiState

/** Directory-cache operation required to restore an explorer session. */
internal sealed interface ExplorerDirectoryReset {
    data class SetContent(
        val path: String,
        val content: List<FileItem>,
    ) : ExplorerDirectoryReset

    data class ClearAndSetPath(
        val path: String,
    ) : ExplorerDirectoryReset

    data class SetPath(
        val path: String,
    ) : ExplorerDirectoryReset
}

/** Pure result of resolving the initial explorer state from [ExplorerStartState]. */
internal data class ExplorerInitPlan(
    val path: String,
    val state: ExplorerUiState,
    val directoryReset: ExplorerDirectoryReset,
    val shouldLoad: Boolean,
    val deferredSelection: List<FileItem>?,
    val searchQuery: String?,
    val restoredSearchContent: List<FileItem>?,
)

private data class StartInputs(
    val restored: ExplorerRestoredState?,
    val restoredContent: List<FileItem>?,
    val path: String,
    val startAtRoot: Boolean,
    val searchMode: Boolean,
    val searchString: String?,
    val moveMode: Boolean,
    val restoredSelected: List<FileItem>,
    val restoredSearchPending: Boolean,
)

private data class ResetResolution(
    val directoryReset: ExplorerDirectoryReset,
    val items: List<FileItem>,
    val initializedContent: Boolean,
    val loading: Boolean,
    val shouldLoad: Boolean,
)

/** Resolves restored content, deferred search selection and start-at-root flags. */
internal object ExplorerStartReducer {
    fun plan(start: ExplorerStartState): ExplorerInitPlan {
        val inputs = resolveInputs(start)
        val reset = resolveReset(inputs, start.loadDirectory)
        val state = buildState(start, inputs, reset)
        val searchQuery = if (inputs.searchMode) inputs.searchString.orEmpty() else null
        val restoredSearchContent = resolveRestoredSearchContent(inputs)
        return ExplorerInitPlan(
            path = inputs.path,
            state = state,
            directoryReset = reset.directoryReset,
            shouldLoad = reset.shouldLoad,
            deferredSelection =
                if (inputs.restoredSearchPending && !inputs.moveMode) {
                    inputs.restoredSelected.toList()
                } else {
                    null
                },
            searchQuery = searchQuery,
            restoredSearchContent = restoredSearchContent,
        )
    }

    private fun resolveInputs(start: ExplorerStartState): StartInputs {
        val restored = start.restored
        val path = restored?.path?.takeIf { it.isNotEmpty() } ?: ExplorerLogic.rootPath(start.remoteName)
        val searchMode = restored?.searchMode == true
        val searchString = if (searchMode) restored?.searchString else null
        val restoredContent = restored?.items
        val restoredSearchPending =
            restored != null &&
                restoredContent != null &&
                restoredContent.isNotEmpty() &&
                searchMode &&
                !searchString.isNullOrEmpty()
        return StartInputs(
            restored = restored,
            restoredContent = restoredContent,
            path = path,
            startAtRoot = restored?.startAtRoot ?: start.startAtRoot,
            searchMode = searchMode,
            searchString = searchString,
            moveMode = restored?.moveMode == true,
            restoredSelected = restored?.selectedItems.orEmpty(),
            restoredSearchPending = restoredSearchPending,
        )
    }

    private fun resolveReset(
        inputs: StartInputs,
        loadDirectory: Boolean,
    ): ResetResolution =
        when {
            inputs.restored != null && inputs.restoredContent != null -> {
                if (inputs.restoredContent.isEmpty()) {
                    ResetResolution(
                        directoryReset = ExplorerDirectoryReset.SetContent(inputs.path, inputs.restoredContent),
                        items = emptyList(),
                        initializedContent = false,
                        loading = loadDirectory,
                        shouldLoad = loadDirectory,
                    )
                } else if (!inputs.restoredSearchPending) {
                    ResetResolution(
                        directoryReset = ExplorerDirectoryReset.SetContent(inputs.path, inputs.restoredContent),
                        items = inputs.restoredContent.toList(),
                        initializedContent = true,
                        loading = false,
                        shouldLoad = false,
                    )
                } else {
                    ResetResolution(
                        directoryReset = ExplorerDirectoryReset.SetContent(inputs.path, inputs.restoredContent),
                        items = emptyList(),
                        initializedContent = false,
                        loading = false,
                        shouldLoad = false,
                    )
                }
            }

            inputs.restored != null -> {
                // Saved content was trimmed: clear the cache and reload the saved path.
                ResetResolution(
                    directoryReset = ExplorerDirectoryReset.ClearAndSetPath(inputs.path),
                    items = emptyList(),
                    initializedContent = false,
                    loading = loadDirectory,
                    shouldLoad = loadDirectory,
                )
            }

            else -> {
                ResetResolution(
                    directoryReset = ExplorerDirectoryReset.SetPath(inputs.path),
                    items = emptyList(),
                    initializedContent = false,
                    loading = loadDirectory,
                    shouldLoad = loadDirectory,
                )
            }
        }

    private fun buildState(
        start: ExplorerStartState,
        inputs: StartInputs,
        reset: ResetResolution,
    ): ExplorerUiState {
        val restored = inputs.restored
        val breadcrumbs =
            ExplorerLogic.breadcrumbs(start.remoteName, start.remoteDisplayName, inputs.path)
        return ExplorerUiState(
            remoteName = start.remoteName,
            remoteDisplayName = start.remoteDisplayName,
            currentPath = inputs.path,
            pathStack =
                if (restored != null) {
                    ExplorerLogic.buildPathStack(start.remoteName, inputs.path)
                } else {
                    emptyList()
                },
            breadcrumbs = breadcrumbs,
            items = reset.items,
            initialized = reset.initializedContent,
            loading = reset.loading,
            sortOrder = start.sortOrder,
            searchMode = inputs.searchMode,
            searchString = inputs.searchString,
            selectedItems =
                if (inputs.moveMode || inputs.restoredSearchPending) {
                    emptyList()
                } else {
                    inputs.restoredSelected
                },
            moveMode = inputs.moveMode,
            moveItems = if (inputs.moveMode) inputs.restoredSelected else emptyList(),
            moveStartPath = restored?.moveStartPath,
            renameItem = restored?.renameItem,
            downloadList = restored?.downloadList.orEmpty(),
            syncRemotePath = restored?.syncRemotePath,
            syncTarget =
                restored
                    ?.syncTarget
                    ?.takeIf { it.isValid() && it.remoteName == start.remoteName },
            syncDirection = if (restored != null) restored.syncDirection else 0,
            startAtRoot = inputs.startAtRoot,
            wrapFileNames = start.wrapFileNames,
            thumbnailsVisible = start.thumbnailsVisible,
            thumbnailSizeLimit = start.thumbnailSizeLimit,
        )
    }

    private fun resolveRestoredSearchContent(inputs: StartInputs): List<FileItem>? =
        when {
            !inputs.searchMode -> null
            inputs.restoredSearchPending -> inputs.restoredContent?.toList().orEmpty()
            else -> emptyList()
        }
}
