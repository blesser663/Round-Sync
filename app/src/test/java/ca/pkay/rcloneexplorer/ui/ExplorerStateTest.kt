@file:Suppress("LongMethod", "LongParameterList")

package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.DirectoryOrganizer
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
class ExplorerStateTest {
    private val drive = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
        size: Long = 10,
        modTime: String = "2026-06-01T00:00:00Z",
        remote: RemoteItem = drive,
    ) = FileItem(remote, path, name, size, modTime, if (isDir) "inode/directory" else "text/plain", isDir, false)

    @Test
    fun pathStackAndBreadcrumbsMatchLegacyFormatting() {
        assertEquals("//drive", ExplorerLogic.rootPath("drive"))
        assertEquals(emptyList<String>(), ExplorerLogic.buildPathStack("drive", "//drive"))
        assertEquals(
            listOf("//drive", "folder", "folder/sub"),
            ExplorerLogic.buildPathStack("drive", "folder/sub/deep"),
        )
        // Legacy loop stops at the leading slash sentinel, leaving only the root entry.
        assertEquals(
            listOf("//drive"),
            ExplorerLogic.buildPathStack("drive", "/folder/sub"),
        )

        assertEquals(
            listOf(
                ExplorerBreadcrumb("My Drive", "//drive"),
                ExplorerBreadcrumb("folder", "folder"),
                ExplorerBreadcrumb("sub", "folder/sub"),
            ),
            ExplorerLogic.initialBreadcrumbs("drive", "My Drive", "folder/sub"),
        )

        val crumbs =
            listOf(
                ExplorerBreadcrumb("My Drive", "//drive"),
                ExplorerBreadcrumb("folder", "folder"),
                ExplorerBreadcrumb("sub", "folder/sub"),
            )
        assertEquals(
            listOf(
                ExplorerBreadcrumb("My Drive", "//drive"),
                ExplorerBreadcrumb("folder", "folder"),
            ),
            ExplorerLogic.removeBreadcrumbsUpTo(crumbs, "folder"),
        )
        assertEquals(crumbs.dropLast(1), ExplorerLogic.removeLastBreadcrumb(crumbs))
        assertEquals(
            listOf(ExplorerBreadcrumb("folder", "folder"), ExplorerBreadcrumb("My Drive", "//drive")),
            ExplorerLogic.cancelMoveBreadcrumbs("drive", "My Drive", "folder"),
        )
        assertEquals(
            listOf(ExplorerBreadcrumb("My Drive", "//drive")),
            ExplorerLogic.cancelMoveBreadcrumbs("drive", "My Drive", "//drive"),
        )
    }

    @Test
    fun directoryPreparationSortsAndFlipsLegacySortToken() {
        val b = file("b.txt", "b.txt", size = 20, modTime = "2026-06-03T00:00:00Z")
        val a = file("a.txt", "a.txt", size = 30, modTime = "2026-06-01T00:00:00Z")
        val folder = file("dir", "dir", isDir = true)
        val prepared =
            ExplorerLogic.prepareDirectory(
                listOf(b, a, folder),
                SortOrder.MOD_TIME_DESCENDING,
                searchMode = false,
                searchString = null,
            )
        assertEquals(listOf("dir", "b.txt", "a.txt"), prepared.sorted.map { it.name })
        assertEquals(prepared.sorted, prepared.visible)
        assertEquals(SortOrder.MOD_TIME_ASCENDING, prepared.sortOrder)

        val filtered =
            ExplorerLogic.prepareDirectory(
                listOf(b, a),
                SortOrder.SIZE_ASCENDING,
                searchMode = true,
                searchString = "b",
            )
        assertEquals(listOf("b.txt", "a.txt"), filtered.sorted.map { it.name })
        assertEquals(listOf("b.txt"), filtered.visible.map { it.name })
        assertEquals(SortOrder.SIZE_DESCENDING, filtered.sortOrder)
    }

    @Test
    fun alphaSortTokenIsStableWhileDateAndSizeFlip() {
        assertEquals(
            SortOrder.ALPHA_ASCENDING,
            DirectoryOrganizerSortHelper.sortCurrent(emptyList(), SortOrder.ALPHA_ASCENDING),
        )
        assertEquals(
            SortOrder.ALPHA_DESCENDING,
            DirectoryOrganizerSortHelper.sortCurrent(emptyList(), SortOrder.ALPHA_DESCENDING),
        )
        assertEquals(
            SortOrder.MOD_TIME_ASCENDING,
            DirectoryOrganizerSortHelper.sortCurrent(emptyList(), SortOrder.MOD_TIME_DESCENDING),
        )
        assertEquals(
            SortOrder.SIZE_DESCENDING,
            DirectoryOrganizerSortHelper.sortCurrent(emptyList(), SortOrder.SIZE_ASCENDING),
        )
    }

    @Test
    fun searchRestoresFullContentAndSkipsUnchangedResults() {
        val content = listOf(file("Alpha", "Alpha"), file("Alpine", "Alpine"), file("Beta", "Beta"))
        assertNull(ExplorerLogic.nextSearchContent(content, content, ""))
        assertEquals(content, ExplorerLogic.nextSearchContent(content, listOf(content[2]), ""))
        val filtered = ExplorerLogic.nextSearchContent(content, content, "al")
        assertEquals(listOf("Alpha", "Alpine"), filtered?.map { it.name })
        assertNull(ExplorerLogic.nextSearchContent(content, filtered!!, "al"))
    }

    @Test
    fun indexedSearchMatchesFilteringAndReturnsIndependentSnapshots() {
        val alpha = file("Alpha", "Alpha")
        val alpine = file("Alpine", "Alpine")
        val beta = file("Beta", "Beta")
        val content = listOf(alpha, alpine, beta)
        val index = DirectoryOrganizer.searchIndex(content)

        val filtered = ExplorerLogic.nextSearchContent(content, content, "al", index)
        assertEquals(listOf("Alpha", "Alpine"), filtered?.map { it.name })
        assertNull(ExplorerLogic.nextSearchContent(content, filtered!!, "al", index))
        val empty = ExplorerLogic.filterForSearch(content, "", index)
        assertEquals(content, empty)
        assertNotSame(content, empty)
        assertThrows(CancellationException::class.java) {
            ExplorerLogic.filterForSearch(content, "al", index) {
                throw CancellationException("cancelled")
            }
        }
    }

    @Test
    fun filterForSearchFallsBackWhenIndexBelongsToDifferentContent() {
        val indexed = listOf(file("Alpha", "Alpha"), file("Beta", "Beta"))
        val other = listOf(file("Gamma", "Gamma"), file("Delta", "Delta"))
        val index = DirectoryOrganizer.searchIndex(indexed)

        assertEquals(
            listOf("Delta"),
            ExplorerLogic.filterForSearch(other, "del", index).map { it.name },
        )
    }

    @Test
    fun sortSelectionMaintainsVisibleSearchSubsetAndSortOrder() {
        val beta = file("beta", "beta", size = 10, modTime = "2026-06-02T00:00:00Z")
        val alpha = file("alpha", "alpha", size = 30, modTime = "2026-06-01T00:00:00Z")
        val alphabet = file("alphabet", "alphabet", size = 20, modTime = "2026-06-03T00:00:00Z")
        val prepared =
            ExplorerLogic.prepareSortedSelection(
                content = listOf(beta, alpha, alphabet),
                sortById = R.id.radio_sort_size,
                sortOrderId = R.id.radio_sort_ascending,
                searchMode = true,
                shownItems = listOf(beta, alpha),
            )
        assertEquals(SortOrder.SIZE_ASCENDING, prepared.sortOrder)
        assertEquals(listOf("beta", "alphabet", "alpha"), prepared.fullSorted.map { it.name })
        assertEquals(listOf("beta", "alpha"), prepared.visible.map { it.name })
    }

    @Test
    fun syncTargetRetainsExplicitRootModeAndRejectsMismatchedCanonicalPaths() {
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = false, relativeSegments = listOf("drive")),
            ExplorerLogic.syncTarget("drive", "/drive", startAtRoot = false),
        )
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("drive")),
            ExplorerLogic.syncTarget("drive", "/drive", startAtRoot = true),
        )
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = false, relativeSegments = emptyList()),
            ExplorerLogic.syncTarget("drive", "//drive", startAtRoot = false),
        )
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = emptyList()),
            ExplorerLogic.syncTarget("drive", "//drive", startAtRoot = true),
        )
        assertNull(ExplorerLogic.syncTarget("drive", "//other/folder", startAtRoot = false))
        assertNull(ExplorerLogic.syncTarget("drive", "//drive/../outside", startAtRoot = true))
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("photo ")),
            ExplorerLogic.syncTarget("drive", "/photo ", startAtRoot = true),
        )
        assertEquals(
            SyncRemoteTarget.create(
                "drive",
                rootMode = false,
                relativeSegments = listOf(" spaced ", "trail "),
            ),
            ExplorerLogic.syncTarget("drive", "/ spaced /trail ", startAtRoot = false),
        )
        assertEquals(
            SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("drive ")),
            ExplorerLogic.syncTarget("drive", "//drive/drive ", startAtRoot = true),
        )
    }

    @Test
    fun mutationPathsAndSyncDirectionsMatchLegacyMapping() {
        assertNull(ExplorerLogic.newDirectoryPath("drive", "//drive", "   "))
        assertEquals("child", ExplorerLogic.newDirectoryPath("drive", "//drive", "child"))
        assertEquals("folder/child", ExplorerLogic.newDirectoryPath("drive", "folder", "child"))
        assertEquals("renamed", ExplorerLogic.renameTargetPath("drive", "//drive", "renamed"))
        assertEquals("folder/renamed", ExplorerLogic.renameTargetPath("drive", "folder", "renamed"))
        assertEquals(
            "//drive",
            ExplorerLogic.movedItemSourceParentPath(file("x.txt", "x.txt"), "drive"),
        )
        assertEquals(
            "folder",
            ExplorerLogic.movedItemSourceParentPath(file("x.txt", "folder/x.txt"), "drive"),
        )
        assertEquals(1, ExplorerLogic.syncDirectionForOption(0))
        assertEquals(2, ExplorerLogic.syncDirectionForOption(1))
        assertEquals(3, ExplorerLogic.syncDirectionForOption(2))
        assertEquals(4, ExplorerLogic.syncDirectionForOption(3))
    }

    @Test
    fun fileAndFolderMenuCapabilitiesMatchLegacyVisibilityRules() {
        val fileItem = file("a.txt", "a.txt")
        val folderItem = file("folder", "folder", isDir = true)
        val cloudFile = ExplorerLogic.fileMenuCapabilities(fileItem, drive)
        assertTrue(cloudFile.showOpenAs)
        assertTrue(cloudFile.showSync.not())
        assertTrue(cloudFile.showLink)
        assertTrue(cloudFile.showDownload)
        assertTrue(cloudFile.showProperties)
        assertTrue(cloudFile.showMove)
        assertTrue(cloudFile.showRename)
        assertTrue(cloudFile.showDelete)
        assertTrue(cloudFile.showServe)

        val cloudFolder = ExplorerLogic.fileMenuCapabilities(folderItem, drive)
        assertFalse(cloudFolder.showOpenAs)
        assertTrue(cloudFolder.showSync)
        assertTrue(cloudFolder.showDownload)

        val localFile = ExplorerLogic.fileMenuCapabilities(fileItem, RemoteItem("local", "local"))
        assertFalse(localFile.showLink)
        assertFalse(localFile.showDownload)
        val localFolder = ExplorerLogic.fileMenuCapabilities(folderItem, RemoteItem("local", "local"))
        assertFalse(localFolder.showSync)

        val aliasFile = ExplorerLogic.fileMenuCapabilities(fileItem, RemoteItem("alias", "alias"))
        assertTrue(aliasFile.showDownload)
        val aliasFolder = ExplorerLogic.fileMenuCapabilities(folderItem, RemoteItem("alias", "alias"))
        assertTrue(aliasFolder.showSync)
        val pathAlias = RemoteItem("alias", "alias").apply { setIsPathAlias(true) }
        assertFalse(ExplorerLogic.fileMenuCapabilities(fileItem, pathAlias).showDownload)
        assertFalse(ExplorerLogic.fileMenuCapabilities(folderItem, pathAlias).showSync)

        val cryptFile = ExplorerLogic.fileMenuCapabilities(fileItem, RemoteItem("crypt", "crypt").setIsCrypt(true))
        assertFalse(cryptFile.showLink)

        val normal =
            ExplorerLogic.folderMenuCapabilities(RemoteItem("sftp", "sftp"), ExplorerChromeMode.NORMAL)
        assertTrue(normal.sortVisible)
        assertTrue(normal.selectAllVisible)
        assertTrue(normal.goToVisible)
        assertTrue(normal.linkVisible)
        assertTrue(normal.serveVisible)
        assertTrue(normal.syncVisible)
        assertFalse(normal.emptyTrashVisible)

        val selection =
            ExplorerLogic.folderMenuCapabilities(RemoteItem("drive", "drive"), ExplorerChromeMode.SELECTION)
        assertTrue(selection.selectAllVisible)
        assertFalse(selection.goToVisible)
        assertFalse(selection.linkVisible)
        assertFalse(selection.serveVisible)
        assertTrue(selection.syncVisible)
        assertFalse(selection.emptyTrashVisible)

        val move =
            ExplorerLogic.folderMenuCapabilities(RemoteItem("drive", "drive"), ExplorerChromeMode.MOVE)
        assertFalse(move.selectAllVisible)
        assertTrue(move.syncVisible)

        val trash =
            ExplorerLogic.folderMenuCapabilities(RemoteItem("drive", "drive"), ExplorerChromeMode.NORMAL)
        assertTrue(trash.emptyTrashVisible)
    }

    @Test
    fun savedStateRoundTripsLegacyKeysAndHandlesMissingSyncDirection() {
        val item = file("a.txt", "folder/a.txt")
        val snapshot =
            ExplorerSnapshot(
                path = "folder",
                items = listOf(item),
                searchMode = true,
                searchString = "a",
                renameItem = item,
                selectedItems = listOf(item),
                moveMode = false,
                moveItems = emptyList(),
                startAtRoot = true,
                downloadList = listOf(item),
                moveStartPath = "//drive",
                syncDirection = 3,
                syncRemotePath = "folder",
            )
        val bundle = Bundle()
        ExplorerSavedState.write(bundle, snapshot)
        assertEquals(
            "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH",
            ExplorerSavedState.SAVED_PATH,
        )
        assertEquals(
            "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE",
            ExplorerSavedState.SAVED_SEARCH_MODE,
        )
        val restored = ExplorerSavedState.read(bundle)!!
        assertEquals("folder", restored.path)
        assertEquals(listOf("a.txt"), restored.items?.map { it.name })
        assertTrue(restored.searchMode)
        assertEquals("a", restored.searchString)
        assertEquals(listOf("a.txt"), restored.selectedItems.map { it.name })
        assertFalse(restored.moveMode)
        assertTrue(restored.startAtRoot)
        assertEquals(listOf("a.txt"), restored.downloadList.map { it.name })
        assertEquals("//drive", restored.moveStartPath)
        assertEquals(3, restored.syncDirection)
        assertEquals("folder", restored.syncRemotePath)

        val legacyBundle = Bundle()
        legacyBundle.putString(ExplorerSavedState.SAVED_PATH, "//drive")
        val legacy = ExplorerSavedState.read(legacyBundle)!!
        assertEquals(-1, legacy.syncDirection)
        assertNull(legacy.items)

        val defaultBundle = Bundle()
        ExplorerSavedState.write(
            defaultBundle,
            snapshot.copy(
                items = emptyList(),
                searchMode = false,
                searchString = null,
                renameItem = null,
                selectedItems = emptyList(),
                startAtRoot = false,
                downloadList = emptyList(),
                moveStartPath = null,
                syncDirection = 0,
                syncRemotePath = null,
            ),
        )
        assertEquals(0, defaultBundle.getInt(ExplorerSavedState.SAVED_SYNC_DIRECTION))
        assertFalse(defaultBundle.containsKey(ExplorerSavedState.SAVED_SEARCH_STRING))
    }

    @Test
    fun oversizedSavedStateDropsContentButKeepsMetadata() {
        val bigItems =
            List(4000) { index ->
                file("file-$index-" + "x".repeat(140), "folder/file-$index")
            }
        val bundle = Bundle()
        ExplorerSavedState.write(
            bundle,
            ExplorerSnapshot(
                path = "folder",
                items = bigItems,
                searchMode = false,
                searchString = null,
                renameItem = null,
                selectedItems = emptyList(),
                moveMode = false,
                moveItems = emptyList(),
                startAtRoot = true,
                downloadList = emptyList(),
                moveStartPath = null,
                syncDirection = 0,
                syncRemotePath = null,
            ),
        )
        assertFalse(bundle.containsKey(ExplorerSavedState.SAVED_CONTENT))
        val restored = ExplorerSavedState.read(bundle)!!
        assertEquals("folder", restored.path)
        assertNull(restored.items)
        assertTrue(restored.startAtRoot)
    }

    @Test
    fun thumbnailParamsUseInjectedAllocatorAndRandomSource() {
        val params =
            ExplorerThumbnailParams.create(
                allocatePort = { preferred, fallback -> if (fallback) preferred + 1 else preferred },
                randomBytes = { it.fill(1) },
            )
        assertEquals(ExplorerThumbnailParams.DEFAULT_PORT + 1, params.port)
        assertEquals("AQEBAQEBAQEBAQEBAQEBAQ", params.auth)
    }

    private object DirectoryOrganizerSortHelper {
        fun sortCurrent(
            items: List<FileItem>,
            sortOrder: Int,
        ): Int = ExplorerLogic.prepareDirectory(items, sortOrder, false, null).sortOrder
    }
}
