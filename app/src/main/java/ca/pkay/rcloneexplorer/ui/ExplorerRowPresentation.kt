package ca.pkay.rcloneexplorer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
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

@Immutable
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

@Immutable
internal data class ExplorerRowConfig(
    val selectionMode: Boolean,
    val moveMode: Boolean,
    val wrapFileNames: Boolean,
    val thumbnailsVisible: Boolean,
    val thumbnailSizeLimit: Long,
)

internal fun explorerRowConfig(state: ExplorerUiState): ExplorerRowConfig =
    ExplorerRowConfig(
        selectionMode = state.hasSelection,
        moveMode = state.moveMode,
        wrapFileNames = state.wrapFileNames,
        thumbnailsVisible = state.thumbnailsVisible,
        thumbnailSizeLimit = state.thumbnailSizeLimit,
    )

internal fun explorerRowPresentation(
    item: FileItem,
    state: ExplorerUiState,
): ExplorerRowPresentation =
    explorerRowPresentation(
        item = item,
        selected = state.isItemSelected(item),
        config = explorerRowConfig(state),
    )

@Suppress("LongParameterList")
internal fun explorerRowPresentation(
    item: FileItem,
    selected: Boolean,
    config: ExplorerRowConfig,
): ExplorerRowPresentation {
    val selectionMode = config.selectionMode
    val enabled = !(config.moveMode && !item.isDir)
    val alpha = if (config.moveMode && !item.isDir) 0.5f else 1f
    val remote = item.remote
    val showModTime = remote?.let { it.isDirectoryModifiedTimeSupported() || !item.isDir } ?: true
    val contentDescription = explorerRowContentDescription(item, showModTime)
    val thumbnailEligible =
        explorerShouldLoadThumbnail(
            item = item,
            thumbnailsVisible = config.thumbnailsVisible,
            thumbnailSizeLimit = config.thumbnailSizeLimit,
        )
    return ExplorerRowPresentation(
        selected = selected,
        selectionMode = selectionMode,
        showOptions = !selectionMode && !config.moveMode,
        enabled = enabled,
        alpha = alpha,
        showModTime = showModTime,
        contentDescription = contentDescription,
        wrapFileName = config.wrapFileNames,
        thumbnailEligible = thumbnailEligible,
        thumbnailSignature = if (thumbnailEligible) explorerThumbnailSignature(item) else null,
    )
}

private fun explorerRowContentDescription(
    item: FileItem,
    showModTime: Boolean,
): String {
    val modTime = if (showModTime) item.humanReadableModTime else ""
    val size = if (!item.isDir) item.humanReadableSize else null
    val separator = ", "
    var capacity = item.name.length
    if (modTime.isNotEmpty()) capacity += separator.length + modTime.length
    if (size != null) capacity += separator.length + size.length
    val builder = StringBuilder(capacity)
    builder.append(item.name)
    if (modTime.isNotEmpty()) builder.append(separator).append(modTime)
    if (size != null) builder.append(separator).append(size)
    return builder.toString()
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
