package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent

/** Navigation callbacks invoked by [ExplorerEventRouter]. */
internal interface ExplorerEventHost {
    fun openDirectory(
        item: FileItem,
        position: Int,
    )

    fun onBreadcrumbClicked(path: String)

    fun cancelMove()

    fun reloadCurrent(silent: Boolean)

    fun onContentChanged(
        remoteName: String?,
        paths: List<String?>,
    )

    fun goTo(
        root: Boolean,
        isSetAsDefault: Boolean,
    )

    fun handleLoadedDirectory(
        path: String,
        items: List<FileItem>?,
        silent: Boolean,
    )
}

/** Routes explorer events to state transitions, controllers and view effects. */
@Suppress("LongParameterList")
internal class ExplorerEventRouter(
    private val host: ExplorerEventHost,
    private val state: ExplorerStateStore,
    private val selection: ExplorerSelectionController,
    private val search: ExplorerSearchController,
    private val content: ExplorerContentController,
    private val mutations: ExplorerMutationController,
    private val actions: ExplorerActionController,
    private val effects: ExplorerEffectDispatcher,
) {
    fun onEvent(event: ExplorerEvent) {
        val simpleEffects = ExplorerSimpleEffectResolver.resolve(event, state.current())
        if (simpleEffects != null) {
            simpleEffects.forEach(effects::send)
        } else if (!handleContentEvent(event) &&
            !handleSelectionEvent(event) &&
            !handleMutationEvent(event)
        ) {
            handleActionEvent(event)
        }
    }

    private fun handleContentEvent(event: ExplorerEvent): Boolean =
        when (event) {
            is ExplorerEvent.ItemClicked -> {
                handleItemClicked(event.item, event.position)
                true
            }

            ExplorerEvent.BackgroundClicked -> {
                onBackgroundClicked()
                true
            }

            is ExplorerEvent.BreadcrumbClicked -> {
                host.onBreadcrumbClicked(event.path)
                true
            }

            is ExplorerEvent.SearchQueryChanged -> {
                search.onSearchQueryChanged(event.query)
                true
            }

            is ExplorerEvent.SearchToggled -> {
                search.toggleSearch(event.queryEmpty)
                true
            }

            is ExplorerEvent.SearchClearClicked -> {
                search.onSearchClearClicked(event.queryEmpty)
                true
            }

            is ExplorerEvent.SortSelected -> {
                content.sortSelected(event.sortById, event.sortOrderId)
                true
            }

            ExplorerEvent.Refresh -> {
                host.reloadCurrent(silent = true)
                true
            }

            is ExplorerEvent.ContentChanged -> {
                host.onContentChanged(event.remoteName, event.paths)
                true
            }

            is ExplorerEvent.DirectoryLoaded -> {
                host.handleLoadedDirectory(event.path, event.items, event.silent)
                true
            }

            else -> {
                false
            }
        }

    private fun handleSelectionEvent(event: ExplorerEvent): Boolean =
        when (event) {
            is ExplorerEvent.ItemLongClicked -> {
                toggleSelection(event.item)
                true
            }

            is ExplorerEvent.ItemIconClicked -> {
                toggleSelection(event.item)
                true
            }

            ExplorerEvent.SelectAll -> {
                state.update(selection::selectAll)
                true
            }

            ExplorerEvent.CancelSelection -> {
                state.update(selection::clearSelection)
                true
            }

            ExplorerEvent.MoveSelected -> {
                startMove(state.current().selectedItems.toList())
                true
            }

            ExplorerEvent.DownloadSelected -> {
                actions.requestDownload(state.current().selectedItems.toList())
                true
            }

            ExplorerEvent.RenameSelected -> {
                val item = state.current().selectedItems.firstOrNull()
                item?.let(mutations::requestRename)
                true
            }

            ExplorerEvent.DeleteSelected -> {
                actions.requestDelete(state.current().selectedItems.toList())
                true
            }

            is ExplorerEvent.MoveRequested -> {
                startMove(event.items)
                true
            }

            ExplorerEvent.CancelMove -> {
                host.cancelMove()
                true
            }

            ExplorerEvent.ConfirmMove -> {
                actions.confirmMove()
                true
            }

            else -> {
                false
            }
        }

    private fun handleMutationEvent(event: ExplorerEvent): Boolean =
        when (event) {
            is ExplorerEvent.CreateFolderSubmitted -> {
                mutations.createFolder(event.input)
                true
            }

            is ExplorerEvent.RenameRequested -> {
                mutations.requestRename(event.item)
                true
            }

            is ExplorerEvent.RenameSubmitted -> {
                mutations.submitRename(event.input)
                true
            }

            is ExplorerEvent.MutationFinished -> {
                mutations.onMutationFinished(event)
                true
            }

            is ExplorerEvent.SetDisplaySettings -> {
                state.update {
                    it.copy(
                        wrapFileNames = event.wrapFileNames,
                        thumbnailsVisible = event.thumbnailsVisible,
                        thumbnailSizeLimit = event.thumbnailSizeLimit,
                    )
                }
                true
            }

            else -> {
                false
            }
        }

    private fun handleActionEvent(event: ExplorerEvent): Boolean =
        when (event) {
            is ExplorerEvent.DeleteRequested -> {
                actions.requestDelete(event.items)
                true
            }

            is ExplorerEvent.DeleteConfirmed -> {
                actions.confirmDelete(event.items)
                true
            }

            is ExplorerEvent.DownloadRequested -> {
                actions.requestDownload(event.items)
                true
            }

            ExplorerEvent.DownloadCancelled -> {
                actions.clearDownloadList()
                true
            }

            is ExplorerEvent.DownloadDestinationSelected -> {
                actions.completeDownload(event.selectedPath)
                true
            }

            is ExplorerEvent.UploadFilesSelected -> {
                actions.queueUploads(event.paths)
                true
            }

            is ExplorerEvent.SyncRequested -> {
                actions.requestSync(event.path)
                true
            }

            is ExplorerEvent.SyncDirectionSelected -> {
                actions.selectSyncDirection(event.direction)
                true
            }

            is ExplorerEvent.SyncDestinationSelected -> {
                actions.completeSync(event.localPath)
                true
            }

            is ExplorerEvent.GoToRoot -> {
                host.goTo(root = true, isSetAsDefault = event.isSetAsDefault)
                true
            }

            is ExplorerEvent.GoToHome -> {
                host.goTo(root = false, isSetAsDefault = event.isSetAsDefault)
                true
            }

            else -> {
                false
            }
        }

    private fun handleItemClicked(
        item: FileItem,
        position: Int,
    ) {
        val snapshot = state.current()
        when {
            snapshot.selectedItems.isNotEmpty() -> toggleSelection(item)
            snapshot.moveMode -> if (item.isDir) host.openDirectory(item, position)
            item.isDir -> host.openDirectory(item, position)
            else -> effects.send(ExplorerEffect.OpenFile(item))
        }
    }

    private fun onBackgroundClicked() {
        val snapshot = state.current()
        when {
            snapshot.selectedItems.isNotEmpty() -> {
                state.set(selection.clearSelection(snapshot))
            }

            snapshot.moveMode -> {
                host.cancelMove()
            }
        }
    }

    private fun toggleSelection(item: FileItem) {
        state.set(selection.toggle(state.current(), item))
    }

    private fun startMove(items: List<FileItem>) {
        if (items.isEmpty()) return
        state.set(selection.startMove(state.current(), items))
    }
}
