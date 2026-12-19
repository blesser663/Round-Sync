package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.ui.ExplorerBreadcrumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExplorerPathHistoryTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
    ) = FileItem(remote, path, name, 10, "2026-06-01T00:00:00Z", "text/plain", false, false)

    @Test
    fun newAndRenamePathsHandleRootModesAndNestedFolders() {
        assertEquals("folder", ExplorerPathHistory.newDirectoryPath("drive", "//drive", "folder"))
        assertEquals("/folder", ExplorerPathHistory.newDirectoryPath("drive", "//drive", "folder", true))
        assertEquals(
            "folder/sub/new",
            ExplorerPathHistory.newDirectoryPath("drive", "folder/sub", "new"),
        )
        assertNull(ExplorerPathHistory.newDirectoryPath("drive", "//drive", "   "))

        assertEquals("renamed", ExplorerPathHistory.renameTargetPath("drive", "//drive", "renamed"))
        assertEquals(
            "/renamed",
            ExplorerPathHistory.renameTargetPath("drive", "//drive", "renamed", startAtRoot = true),
        )
        assertEquals(
            "folder/sub/renamed",
            ExplorerPathHistory.renameTargetPath("drive", "folder/sub", "renamed"),
        )
    }

    @Test
    fun breadcrumbStackAndSourceParentRulesPreserveLegacyShape() {
        val stack = listOf("//drive", "folder", "folder/sub")
        assertEquals(
            listOf("//drive"),
            ExplorerPathHistory.pathStackAfterBreadcrumb(stack, "folder"),
        )
        assertEquals(
            emptyList<String>(),
            ExplorerPathHistory.pathStackAfterBreadcrumb(stack, "//drive"),
        )
        assertEquals(
            emptyList<String>(),
            ExplorerPathHistory.pathStackAfterBreadcrumb(stack, "missing"),
        )

        val nested = file("report.txt", "folder/sub/report.txt")
        assertEquals(
            "folder/sub",
            ExplorerPathHistory.movedItemSourceParentPath(nested, "drive"),
        )
        val rootItem = file("report.txt", "report.txt")
        assertEquals(
            "//drive",
            ExplorerPathHistory.movedItemSourceParentPath(rootItem, "drive"),
        )

        assertEquals(
            listOf(ExplorerBreadcrumb("Remote", "//remote")),
            ExplorerPathHistory.initialBreadcrumbs("remote", "Remote", "//remote"),
        )
        assertEquals(
            listOf(
                ExplorerBreadcrumb("Remote", "//remote"),
                ExplorerBreadcrumb("folder", "folder"),
                ExplorerBreadcrumb("sub", "folder/sub"),
            ),
            ExplorerPathHistory.breadcrumbs("remote", "Remote", "folder/sub"),
        )
    }

    @Test
    fun scrollPositionsRestorePerPathValues() {
        val positions = ExplorerScrollPositions()
        assertNull(positions.positionFor("//drive"))
        positions.record("//drive", 4)
        positions.record("folder", 9)
        assertEquals(4, positions.positionFor("//drive"))
        assertEquals(9, positions.positionFor("folder"))
        positions.record("//drive", 1)
        assertEquals(1, positions.positionFor("//drive"))
    }
}
