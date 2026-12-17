package ca.pkay.rcloneexplorer.ui

import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

internal enum class ExplorerBodyState {
    BLANK,
    LOADING,
    EMPTY_FOLDER,
    NO_SEARCH_RESULTS,
    ERROR,
    CONTENT,
}

internal data class ExplorerRowPresentation(
    val selected: Boolean,
    val selectionMode: Boolean,
    val showOptions: Boolean,
    val enabled: Boolean,
    val alpha: Float,
    val showModTime: Boolean,
    val contentDescription: String,
    val wrapFileName: Boolean,
    val thumbnailEligible: Boolean,
    val thumbnailSignature: String?,
)

internal data class ExplorerFileMenuOption(
    val id: Int,
    @StringRes val labelRes: Int,
    val event: ExplorerEvent,
)

internal fun explorerBodyState(state: ExplorerUiState): ExplorerBodyState =
    when {
        !state.initialized && state.loading -> {
            ExplorerBodyState.LOADING
        }

        !state.initialized -> {
            ExplorerBodyState.BLANK
        }

        state.directoryError != null -> {
            ExplorerBodyState.ERROR
        }

        state.loading && state.items.isEmpty() -> {
            ExplorerBodyState.LOADING
        }

        state.showEmptyState -> {
            if (state.searchMode) ExplorerBodyState.NO_SEARCH_RESULTS else ExplorerBodyState.EMPTY_FOLDER
        }

        else -> {
            ExplorerBodyState.CONTENT
        }
    }

internal fun explorerRowPresentation(
    item: FileItem,
    state: ExplorerUiState,
): ExplorerRowPresentation {
    val isSelected = state.selectedItems.contains(item)
    val selectionMode = state.hasSelection
    val enabled = !(state.moveMode && !item.isDir)
    val alpha = if (state.moveMode && !item.isDir) 0.5f else 1f
    val remote = item.remote
    val showModTime = remote?.let { it.isDirectoryModifiedTimeSupported() || !item.isDir } ?: true
    val contentDescription =
        buildList {
            add(item.name)
            if (showModTime && item.humanReadableModTime.isNotEmpty()) {
                add(item.humanReadableModTime)
            }
            if (!item.isDir) {
                add(item.humanReadableSize)
            }
        }.joinToString(", ")
    val thumbnailEligible =
        explorerShouldLoadThumbnail(
            item = item,
            thumbnailsVisible = state.thumbnailsVisible,
            thumbnailSizeLimit = state.thumbnailSizeLimit,
        )
    return ExplorerRowPresentation(
        selected = isSelected,
        selectionMode = selectionMode,
        showOptions = !selectionMode && !state.moveMode,
        enabled = enabled,
        alpha = alpha,
        showModTime = showModTime,
        contentDescription = contentDescription,
        wrapFileName = state.wrapFileNames,
        thumbnailEligible = thumbnailEligible,
        thumbnailSignature = if (thumbnailEligible) explorerThumbnailSignature(item) else null,
    )
}

internal fun explorerShouldLoadThumbnail(
    item: FileItem,
    thumbnailsVisible: Boolean,
    thumbnailSizeLimit: Long,
): Boolean {
    val remote = item.remote
    val isMedia = item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")
    return thumbnailsVisible &&
        !item.isDir &&
        remote != null &&
        isMedia &&
        item.size <= thumbnailSizeLimit
}

internal fun explorerThumbnailSignature(item: FileItem): String =
    "${item.remote?.name}:${item.path}:${item.modTime}:${item.size}"

internal fun explorerFileMenuOptions(
    item: FileItem,
    remote: RemoteItem?,
): List<ExplorerFileMenuOption> {
    val capabilities =
        if (remote != null) {
            ExplorerLogic.fileMenuCapabilities(item, remote)
        } else {
            ExplorerFileMenuCapabilities(
                showOpenAs = !item.isDir,
                showDownload = true,
                showLink = false,
                showSync = false,
            )
        }
    return buildList {
        add(
            ExplorerFileMenuOption(
                R.id.action_file_properties,
                R.string.properties,
                ExplorerEvent.PropertiesRequested(item),
            ),
        )
        if (capabilities.showOpenAs) {
            add(
                ExplorerFileMenuOption(
                    R.id.action_open_as,
                    R.string.open_as,
                    ExplorerEvent.OpenAsDialogRequested(item),
                ),
            )
        }
        if (capabilities.showDownload) {
            add(
                ExplorerFileMenuOption(
                    R.id.action_download,
                    R.string.download,
                    ExplorerEvent.DownloadRequested(listOf(item)),
                ),
            )
        }
        add(ExplorerFileMenuOption(R.id.action_move, R.string.move, ExplorerEvent.MoveRequested(listOf(item))))
        add(ExplorerFileMenuOption(R.id.action_rename, R.string.rename, ExplorerEvent.RenameRequested(item)))
        add(ExplorerFileMenuOption(R.id.action_delete, R.string.delete, ExplorerEvent.DeleteRequested(listOf(item))))
        if (capabilities.showLink) {
            add(ExplorerFileMenuOption(R.id.action_link, R.string.link, ExplorerEvent.LinkRequested(item.path)))
        }
        add(ExplorerFileMenuOption(R.id.action_serve, R.string.serve, ExplorerEvent.FileServeRequested(item)))
        if (capabilities.showSync) {
            add(ExplorerFileMenuOption(R.id.action_sync, R.string.sync, ExplorerEvent.SyncRequested(item.path)))
        }
    }
}
