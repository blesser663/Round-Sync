package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerToast
import ca.pkay.rcloneexplorer.ui.ExplorerUiState

/** Maps explorer events that only emit view effects without changing state. */
internal object ExplorerSimpleEffectResolver {
    fun resolve(
        event: ExplorerEvent,
        state: ExplorerUiState,
    ): List<ExplorerEffect>? =
        resolveItemEvent(event, state)
            ?: resolveDialogEvent(event, state)
            ?: resolveResultEvent(event)

    private fun resolveItemEvent(
        event: ExplorerEvent,
        state: ExplorerUiState,
    ): List<ExplorerEffect>? =
        when (event) {
            is ExplorerEvent.ItemOptionsClicked -> {
                listOf(ExplorerEffect.ShowFileMenu(event.item))
            }

            is ExplorerEvent.LinkRequested -> {
                listOf(ExplorerEffect.GenerateLink(event.path, state.startAtRoot))
            }

            is ExplorerEvent.PropertiesRequested -> {
                listOf(ExplorerEffect.ShowFileProperties(event.item))
            }

            is ExplorerEvent.OpenAsDialogRequested -> {
                listOf(ExplorerEffect.ShowOpenAsDialog(event.item))
            }

            is ExplorerEvent.OpenAsOptionSelected -> {
                listOf(ExplorerEffect.OpenFile(event.item, event.mode))
            }

            is ExplorerEvent.FileServeRequested -> {
                listOf(ExplorerEffect.ShowFileServeDialog(event.item, state.startAtRoot))
            }

            else -> {
                null
            }
        }

    private fun resolveDialogEvent(
        event: ExplorerEvent,
        state: ExplorerUiState,
    ): List<ExplorerEffect>? =
        when (event) {
            ExplorerEvent.NewFolderDialogRequested -> {
                listOf(ExplorerEffect.ShowNewFolderDialog)
            }

            ExplorerEvent.SortDialogRequested -> {
                listOf(ExplorerEffect.ShowSortDialog(state.sortOrder))
            }

            ExplorerEvent.ServeDialogRequested -> {
                listOf(ExplorerEffect.ShowServeDialog)
            }

            ExplorerEvent.GoToDialogRequested -> {
                listOf(ExplorerEffect.ShowGoToDialog)
            }

            ExplorerEvent.EmptyTrashRequested -> {
                listOf(ExplorerEffect.ShowEmptyTrashDialog)
            }

            ExplorerEvent.EmptyTrashConfirmed -> {
                listOf(ExplorerEffect.EmptyTrash)
            }

            ExplorerEvent.UploadRequested -> {
                listOf(ExplorerEffect.LaunchUploadPicker)
            }

            else -> {
                null
            }
        }

    private fun resolveResultEvent(event: ExplorerEvent): List<ExplorerEffect>? =
        when (event) {
            is ExplorerEvent.EmptyTrashFinished -> {
                listOf(
                    ExplorerEffect.ShowToast(
                        if (event.success) {
                            ExplorerToast.TRASH_EMPTIED
                        } else {
                            ExplorerToast.TRASH_EMPTY_FAILED
                        },
                    ),
                )
            }

            is ExplorerEvent.LinkFinished -> {
                listOf(ExplorerEffect.ShowLinkResult(event.link))
            }

            else -> {
                null
            }
        }
}
