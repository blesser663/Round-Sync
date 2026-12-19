package ca.pkay.rcloneexplorer.ui

import android.os.Parcel
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerScreenLogicTest {
    private val remote = RemoteItem("drive", "drive")

    @Suppress("LongParameterList")
    private fun file(
        name: String,
        path: String = name,
        isDir: Boolean = false,
        size: Long = 10,
        modTime: String = "2026-06-01T00:00:00Z",
        mimeType: String = if (isDir) "inode/directory" else "text/plain",
    ) = FileItem(remote, path, name, size, modTime, mimeType, isDir, false)

    @Test
    fun stateEqualityAndHashCoverMetadataAndSelectedItems() {
        val first = file("report.txt", size = 10)
        val sameContent = file("report.txt", size = 10)
        val refreshed = file("report.txt", size = 4096, modTime = "2026-06-05T12:00:00Z")

        assertEquals(first, sameContent)
        assertEquals(first.hashCode(), sameContent.hashCode())
        val base = ExplorerUiState(items = listOf(first), initialized = true)
        val same = ExplorerUiState(items = listOf(sameContent), initialized = true)
        assertEquals(base, same)
        assertEquals(base.hashCode(), same.hashCode())

        val updated = ExplorerUiState(items = listOf(refreshed), initialized = true)
        assertNotEquals(base, updated)

        val selectedBase =
            base.copy(
                selectedItems = listOf(first),
                moveItems = listOf(first),
                renameItem = first,
                downloadList = listOf(first),
            )
        val selectedSame =
            same.copy(
                selectedItems = listOf(sameContent),
                moveItems = listOf(sameContent),
                renameItem = sameContent,
                downloadList = listOf(sameContent),
            )
        assertEquals(selectedBase, selectedSame)
        assertEquals(selectedBase.hashCode(), selectedSame.hashCode())

        val otherSelection = base.copy(selectedItems = listOf(file("other.txt")))
        assertNotEquals(selectedBase, otherSelection)
        val otherDownload = base.copy(downloadList = listOf(file("other.txt")))
        assertNotEquals(selectedBase, otherDownload)
    }

    @Test
    fun selectionAndScrollCopiesReuseCachedItemHashAndSelectionLookup() {
        val first = file("first.txt")
        val second = file("second.txt")
        val items = CountingList(listOf(first, second))
        val base = ExplorerUiState(items = items, initialized = true)
        val initialHash = base.itemContentHash
        val initialReads = items.reads
        assertTrue(initialReads > 0)

        val scrollCopy = base.copy(scrollPosition = 3, scrollOffset = 12)
        assertNotEquals(base, scrollCopy)
        assertEquals(initialHash, scrollCopy.itemContentHash)
        scrollCopy.hashCode()
        assertEquals(initialReads, items.reads)

        val selected = CountingList(listOf(first))
        val selection = base.copy(selectedItems = selected)
        assertTrue(selection.isItemSelected(first))
        val lookupReads = selected.reads
        assertFalse(selection.isItemSelected(second))
        assertTrue(selection.isItemSelected(first))
        assertEquals(lookupReads, selected.reads)
        assertEquals(initialReads, items.reads)

        val selectionCopy = selection.copy(moveMode = true)
        assertTrue(selectionCopy.isItemSelected(first))
        assertEquals(lookupReads, selected.reads)

        val selectionCopyHash = selectionCopy.hashCode()
        selection.hashCode()
        assertEquals(initialReads, items.reads)
        assertFalse(selectionCopyHash == selection.hashCode())
    }

    @Test
    fun fileItemParcelRoundTripPreservesLazyMetadata() {
        val item =
            file(
                "photo.png",
                path = "folder/photo.png",
                size = 2048,
                modTime = "2026-06-01T00:00:00Z",
                mimeType = "image/png",
            )
        val parcel = Parcel.obtain()
        try {
            item.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = FileItem.CREATOR.createFromParcel(parcel)
            assertEquals(item.remote, restored.remote)
            assertEquals(item.path, restored.path)
            assertEquals(item.name, restored.name)
            assertEquals(item.size, restored.size)
            assertEquals(item.modTime, restored.modTime)
            assertEquals(item.humanReadableSize, restored.humanReadableSize)
            assertEquals(item.humanReadableModTime, restored.humanReadableModTime)
            assertEquals(item.formattedModTime, restored.formattedModTime)
            assertEquals(item.mimeType, restored.mimeType)
            assertEquals(item.isDir, restored.isDir)
            assertEquals(item.rootMode, restored.rootMode)
            assertEquals(item.listKey, restored.listKey)
        } finally {
            parcel.recycle()
        }
    }

    private class CountingList<T>(
        private val delegate: List<T>,
    ) : AbstractList<T>() {
        var reads: Int = 0
            private set

        override val size: Int
            get() = delegate.size

        override fun get(index: Int): T {
            reads++
            return delegate[index]
        }
    }

    @Test
    fun moveConfirmEnabledRequiresLoadedErrorFreeDestination() {
        assertFalse(ExplorerUiState(moveMode = true).moveConfirmEnabled)
        assertFalse(
            ExplorerUiState(moveMode = true, initialized = true, loading = true)
                .moveConfirmEnabled,
        )
        assertFalse(
            ExplorerUiState(
                moveMode = true,
                initialized = true,
                directoryError = ExplorerDirectoryError.GENERIC,
            ).moveConfirmEnabled,
        )
        assertTrue(
            ExplorerUiState(moveMode = true, initialized = true)
                .moveConfirmEnabled,
        )
    }

    @Test
    fun rowPresentationTracksSelectionMoveMetadataAndDisplaySettings() {
        val photo = file("photo.png", size = 10, mimeType = "image/png")
        val folder = file("folder", isDir = true)
        val initialState = ExplorerUiState(items = listOf(photo, folder), initialized = true)
        val initial = explorerRowPresentation(photo, initialState)
        assertFalse(initial.selected)
        assertTrue(initial.showOptions)
        assertTrue(initial.enabled)
        assertTrue(initial.wrapFileName)
        assertFalse(initial.thumbnailEligible)
        assertTrue(initial.contentDescription.contains("photo.png"))
        assertTrue(initial.contentDescription.contains(photo.humanReadableSize))

        val selectedState = initialState.copy(selectedItems = listOf(photo))
        val selected = explorerRowPresentation(photo, selectedState)
        assertTrue(selected.selected)
        assertTrue(selected.selectionMode)
        assertFalse(selected.showOptions)

        val moveState = initialState.copy(moveMode = true, moveItems = listOf(folder))
        val disabledFile = explorerRowPresentation(photo, moveState)
        assertFalse(disabledFile.enabled)
        assertFalse(disabledFile.showOptions)
        assertEquals(0.5f, disabledFile.alpha)
        assertTrue(explorerRowPresentation(folder, moveState).enabled)

        val refreshed = file("photo.png", size = 80, modTime = "2026-06-05T12:00:00Z", mimeType = "image/png")
        val refreshedState =
            initialState.copy(
                items = listOf(refreshed, folder),
                wrapFileNames = false,
                thumbnailsVisible = true,
                thumbnailSizeLimit = 100,
            )
        val display = explorerRowPresentation(refreshed, refreshedState)
        assertFalse(display.wrapFileName)
        assertTrue(display.thumbnailEligible)
        assertTrue(display.contentDescription.contains(refreshed.humanReadableSize))
        assertNotEquals(initial.thumbnailSignature, display.thumbnailSignature)

        val limitBlocked =
            explorerRowPresentation(photo, initialState.copy(thumbnailsVisible = true, thumbnailSizeLimit = 1))
        assertFalse(limitBlocked.thumbnailEligible)
        val selectionOnly =
            explorerRowPresentation(
                photo,
                initialState.copy(thumbnailsVisible = true, thumbnailSizeLimit = 100, selectedItems = listOf(photo)),
            )
        val displayOnly =
            explorerRowPresentation(photo, initialState.copy(thumbnailsVisible = true, thumbnailSizeLimit = 100))
        assertTrue(selectionOnly.thumbnailEligible)
        assertEquals(displayOnly.thumbnailSignature, selectionOnly.thumbnailSignature)

        val selectedConfig = explorerRowConfig(selectedState)
        assertEquals(selected, explorerRowPresentation(photo, selectedState.isItemSelected(photo), selectedConfig))
    }

    @Test
    fun fileMenuOptionsMatchCapabilitiesAndLegacyActions() {
        val photo = file("photo.txt")
        val folder = file("folder", isDir = true)

        val fileOptions = explorerFileMenuOptions(photo, remote)
        assertEquals(
            listOf(
                R.id.action_file_properties,
                R.id.action_open_as,
                R.id.action_download,
                R.id.action_move,
                R.id.action_rename,
                R.id.action_delete,
                R.id.action_link,
                R.id.action_serve,
            ),
            fileOptions.map { it.id },
        )
        assertEquals(ExplorerEvent.PropertiesRequested(photo), fileOptions.first().event)
        assertEquals(
            ExplorerEvent.DownloadRequested(listOf(photo)),
            fileOptions.first { it.id == R.id.action_download }.event,
        )
        assertEquals(
            ExplorerEvent.LinkRequested(photo.path),
            fileOptions.first { it.id == R.id.action_link }.event,
        )
        assertTrue(fileOptions.none { it.id == R.id.action_sync })
        assertTrue(fileOptions.all { it.labelRes != 0 })

        val folderOptions = explorerFileMenuOptions(folder, remote)
        assertTrue(folderOptions.none { it.id == R.id.action_open_as })
        assertTrue(folderOptions.any { it.id == R.id.action_sync })
        assertTrue(folderOptions.any { it.id == R.id.action_download })
        assertEquals(
            ExplorerEvent.SyncRequested(folder.path),
            folderOptions.first { it.id == R.id.action_sync }.event,
        )
    }

    @Test
    fun bodyStateMapsLoadingEmptySearchAndContent() {
        assertEquals(ExplorerBodyState.BLANK, explorerBodyState(ExplorerUiState()))
        assertEquals(
            ExplorerBodyState.LOADING,
            explorerBodyState(ExplorerUiState(loading = true, initialized = false)),
        )
        assertEquals(
            ExplorerBodyState.EMPTY_FOLDER,
            explorerBodyState(ExplorerUiState(initialized = true, items = emptyList())),
        )
        assertEquals(
            ExplorerBodyState.NO_SEARCH_RESULTS,
            explorerBodyState(
                ExplorerUiState(
                    initialized = true,
                    items = emptyList(),
                    searchMode = true,
                    searchString = "zzz",
                ),
            ),
        )
        assertEquals(
            ExplorerBodyState.CONTENT,
            explorerBodyState(ExplorerUiState(initialized = true, items = listOf(file("photo.txt")))),
        )
    }
}
