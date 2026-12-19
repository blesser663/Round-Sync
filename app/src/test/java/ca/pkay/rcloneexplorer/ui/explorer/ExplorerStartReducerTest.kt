package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb
import ca.pkay.rcloneexplorer.ui.ExplorerRestoredState
import ca.pkay.rcloneexplorer.ui.ExplorerStartState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerStartReducerTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String = name,
    ) = FileItem(remote, path, name, 10, "2026-06-01T00:00:00Z", "text/plain", false, false)

    private fun start(
        restored: ExplorerRestoredState? = null,
        loadDirectory: Boolean = true,
        startAtRoot: Boolean = false,
        sortOrder: Int = 7,
    ) = ExplorerStartState(
        remoteName = "drive",
        remoteDisplayName = "My Drive",
        sortOrder = sortOrder,
        startAtRoot = startAtRoot,
        restored = restored,
        loadDirectory = loadDirectory,
    )

    @Test
    fun freshStartUsesRootAndRequestsDirectoryLoad() {
        val plan = ExplorerStartReducer.plan(start(startAtRoot = true, sortOrder = 9))
        assertEquals("//drive", plan.path)
        assertEquals(ExplorerDirectoryReset.SetPath("//drive"), plan.directoryReset)
        assertTrue(plan.shouldLoad)
        assertNull(plan.deferredSelection)
        assertNull(plan.searchQuery)
        assertNull(plan.restoredSearchContent)
        val state = plan.state
        assertEquals("//drive", state.currentPath)
        assertTrue(state.pathStack.isEmpty())
        assertEquals(listOf(ExplorerBreadcrumb("My Drive", "//drive")), state.breadcrumbs)
        assertTrue(state.loading)
        assertFalse(state.initialized)
        assertTrue(state.items.isEmpty())
        assertTrue(state.startAtRoot)
        assertEquals(9, state.sortOrder)
    }

    @Test
    fun restoredContentLoadsImmediatelyWithoutNetworkRefresh() {
        val first = file("a.txt", "folder/a.txt")
        val second = file("b.txt", "folder/b.txt")
        val restored =
            ExplorerRestoredState(
                path = "folder",
                items = listOf(first, second),
                selectedItems = listOf(first),
                startAtRoot = true,
                moveStartPath = "//other",
                syncDirection = 1,
                syncRemotePath = "folder",
            )
        val plan = ExplorerStartReducer.plan(start(restored = restored, loadDirectory = true))

        assertEquals("folder", plan.path)
        assertEquals(
            ExplorerDirectoryReset.SetContent("folder", listOf(first, second)),
            plan.directoryReset,
        )
        assertFalse(plan.shouldLoad)
        assertNull(plan.searchQuery)
        assertNull(plan.restoredSearchContent)
        val state = plan.state
        assertEquals(listOf(first, second), state.items)
        assertTrue(state.initialized)
        assertFalse(state.loading)
        assertEquals(listOf("//drive"), state.pathStack)
        assertEquals(
            listOf(
                ExplorerBreadcrumb("My Drive", "//drive"),
                ExplorerBreadcrumb("folder", "folder"),
            ),
            state.breadcrumbs,
        )
        assertEquals(listOf(first), state.selectedItems)
        assertTrue(state.startAtRoot)
        assertEquals("//other", state.moveStartPath)
        assertEquals(1, state.syncDirection)
        assertEquals("folder", state.syncRemotePath)
    }

    @Test
    fun emptyRestoredContentReloadsAccordingToStartFlag() {
        val reloadPlan =
            ExplorerStartReducer.plan(
                start(
                    restored = ExplorerRestoredState(path = "folder", items = emptyList()),
                    loadDirectory = true,
                ),
            )
        assertEquals(
            ExplorerDirectoryReset.SetContent("folder", emptyList()),
            reloadPlan.directoryReset,
        )
        assertTrue(reloadPlan.shouldLoad)
        assertTrue(reloadPlan.state.loading)
        assertFalse(reloadPlan.state.initialized)

        val noReloadPlan =
            ExplorerStartReducer.plan(
                start(
                    restored = ExplorerRestoredState(path = "folder", items = emptyList()),
                    loadDirectory = false,
                ),
            )
        assertFalse(noReloadPlan.shouldLoad)
        assertFalse(noReloadPlan.state.loading)
    }

    @Test
    fun trimmedRestoredContentClearsCacheAndKeepsReloadFlag() {
        val plan =
            ExplorerStartReducer.plan(
                start(
                    restored = ExplorerRestoredState(path = "folder", items = null),
                    loadDirectory = false,
                ),
            )
        assertEquals(ExplorerDirectoryReset.ClearAndSetPath("folder"), plan.directoryReset)
        assertFalse(plan.shouldLoad)
        assertFalse(plan.state.loading)
        assertFalse(plan.state.initialized)
        assertTrue(plan.state.items.isEmpty())
        assertEquals(listOf("//drive"), plan.state.pathStack)
    }

    @Test
    fun restoredSearchDefersSelectionUntilFilteredContentCommits() {
        val first = file("a.txt", "folder/a.txt")
        val second = file("b.txt", "folder/b.txt")
        val restored =
            ExplorerRestoredState(
                path = "folder",
                items = listOf(first, second),
                searchMode = true,
                searchString = "a",
                selectedItems = listOf(first),
            )
        val plan = ExplorerStartReducer.plan(start(restored = restored))

        assertEquals(
            ExplorerDirectoryReset.SetContent("folder", listOf(first, second)),
            plan.directoryReset,
        )
        assertFalse(plan.shouldLoad)
        assertEquals(listOf(first), plan.deferredSelection)
        assertEquals("a", plan.searchQuery)
        assertEquals(listOf(first, second), plan.restoredSearchContent)
        val state = plan.state
        assertTrue(state.items.isEmpty())
        assertFalse(state.initialized)
        assertFalse(state.loading)
        assertTrue(state.searchMode)
        assertEquals("a", state.searchString)
        assertTrue(state.selectedItems.isEmpty())
    }

    @Test
    fun restoredMoveModeKeepsMoveItemsWithoutDeferringSelection() {
        val first = file("a.txt", "folder/a.txt")
        val restored =
            ExplorerRestoredState(
                path = "folder",
                items = listOf(first),
                searchMode = true,
                searchString = "a",
                selectedItems = listOf(first),
                moveMode = true,
                moveStartPath = "//drive",
            )
        val plan = ExplorerStartReducer.plan(start(restored = restored))

        assertNull(plan.deferredSelection)
        assertEquals("a", plan.searchQuery)
        assertEquals(listOf(first), plan.restoredSearchContent)
        val state = plan.state
        assertTrue(state.moveMode)
        assertEquals(listOf(first), state.moveItems)
        assertEquals("//drive", state.moveStartPath)
        assertTrue(state.selectedItems.isEmpty())
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun syncTargetIsKeptOnlyForCurrentRemoteAndValidTarget() {
        val valid = SyncRemoteTarget.create("drive", rootMode = true, relativeSegments = listOf("folder"))
        val matching =
            ExplorerStartReducer.plan(
                start(restored = ExplorerRestoredState(path = "folder", items = null, syncTarget = valid)),
            )
        assertEquals(valid, matching.state.syncTarget)

        val otherRemote =
            SyncRemoteTarget.create("other", rootMode = true, relativeSegments = listOf("folder"))
        val mismatched =
            ExplorerStartReducer.plan(
                start(restored = ExplorerRestoredState(path = "folder", items = null, syncTarget = otherRemote)),
            )
        assertNull(mismatched.state.syncTarget)

        val invalid =
            SyncRemoteTarget(
                version = 99,
                remoteName = "drive",
                rootMode = true,
                relativeSegments = emptyList(),
            )
        val invalidPlan =
            ExplorerStartReducer.plan(
                start(restored = ExplorerRestoredState(path = "folder", items = null, syncTarget = invalid)),
            )
        assertNull(invalidPlan.state.syncTarget)
    }
}
