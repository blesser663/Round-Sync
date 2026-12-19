package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerEvent
import ca.pkay.rcloneexplorer.ui.ExplorerOpenMode
import ca.pkay.rcloneexplorer.ui.ExplorerToast
import ca.pkay.rcloneexplorer.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerSimpleEffectResolverTest {
    private val remote = RemoteItem("drive", "drive")
    private val item =
        FileItem(
            remote = remote,
            path = "folder/file.txt",
            name = "file.txt",
            size = 10,
            modTime = "2026-06-01T00:00:00Z",
            mimeType = "text/plain",
            isDir = false,
            startAtRoot = false,
        )
    private val state = ExplorerUiState(startAtRoot = true, sortOrder = 42)

    @Test
    fun itemEventsEmitTheirViewEffectsUsingCurrentState() {
        assertEquals(
            listOf(ExplorerEffect.ShowFileMenu(item)),
            resolve(ExplorerEvent.ItemOptionsClicked(item)),
        )
        assertEquals(
            listOf(ExplorerEffect.GenerateLink("folder", startAtRoot = true)),
            resolve(ExplorerEvent.LinkRequested("folder")),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowFileProperties(item)),
            resolve(ExplorerEvent.PropertiesRequested(item)),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowOpenAsDialog(item)),
            resolve(ExplorerEvent.OpenAsDialogRequested(item)),
        )
        assertEquals(
            listOf(ExplorerEffect.OpenFile(item, ExplorerOpenMode.IMAGE)),
            resolve(ExplorerEvent.OpenAsOptionSelected(item, ExplorerOpenMode.IMAGE)),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowFileServeDialog(item, startAtRoot = true)),
            resolve(ExplorerEvent.FileServeRequested(item)),
        )
    }

    @Test
    fun dialogEventsEmitSimpleEffects() {
        assertEquals(
            listOf(ExplorerEffect.ShowNewFolderDialog),
            resolve(ExplorerEvent.NewFolderDialogRequested),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowSortDialog(42)),
            resolve(ExplorerEvent.SortDialogRequested),
        )
        assertEquals(listOf(ExplorerEffect.ShowServeDialog), resolve(ExplorerEvent.ServeDialogRequested))
        assertEquals(listOf(ExplorerEffect.ShowGoToDialog), resolve(ExplorerEvent.GoToDialogRequested))
        assertEquals(listOf(ExplorerEffect.ShowEmptyTrashDialog), resolve(ExplorerEvent.EmptyTrashRequested))
        assertEquals(listOf(ExplorerEffect.EmptyTrash), resolve(ExplorerEvent.EmptyTrashConfirmed))
        assertEquals(listOf(ExplorerEffect.LaunchUploadPicker), resolve(ExplorerEvent.UploadRequested))
    }

    @Test
    fun resultEventsMapToastAndLinkResults() {
        assertEquals(
            listOf(ExplorerEffect.ShowToast(ExplorerToast.TRASH_EMPTIED)),
            resolve(ExplorerEvent.EmptyTrashFinished(success = true)),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowToast(ExplorerToast.TRASH_EMPTY_FAILED)),
            resolve(ExplorerEvent.EmptyTrashFinished(success = false)),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowLinkResult("https://example.test/link")),
            resolve(ExplorerEvent.LinkFinished("https://example.test/link")),
        )
        assertEquals(
            listOf(ExplorerEffect.ShowLinkResult(null)),
            resolve(ExplorerEvent.LinkFinished(null)),
        )
    }

    @Test
    fun stateChangingEventsAreNotResolvedAsSimpleEffects() {
        assertNull(resolve(ExplorerEvent.Refresh))
        assertNull(resolve(ExplorerEvent.SelectAll))
        assertNull(resolve(ExplorerEvent.SearchQueryChanged("query")))
        assertNull(
            resolve(
                ExplorerEvent.SetDisplaySettings(
                    wrapFileNames = false,
                    thumbnailsVisible = true,
                    thumbnailSizeLimit = 20,
                ),
            ),
        )
    }

    private fun resolve(event: ExplorerEvent): List<ExplorerEffect>? =
        ExplorerSimpleEffectResolver.resolve(event, state)
}
