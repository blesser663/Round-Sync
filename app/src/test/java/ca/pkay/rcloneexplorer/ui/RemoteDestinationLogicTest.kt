package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteDestinationLogicTest {
    private data class TestItem(
        override val name: String,
        override val size: Long = 0,
        override val modTime: Long = 0,
        override val isDir: Boolean = false,
    ) : ExplorerItem

    private val items =
        listOf(
            TestItem("beta", size = 10, modTime = 5),
            TestItem("zeta", size = 1, modTime = 1, isDir = true),
            TestItem("Alpha", size = 2, modTime = 9),
            TestItem("dir2", size = 8, modTime = 3, isDir = true),
        )

    private fun sortedNames(sortOrder: Int): List<String> =
        RemoteDestinationLogic.sort(items, sortOrder).map { it.name }

    @Test
    fun rootAndDisplayPathsPreserveRemotePrefixRules() {
        assertEquals("//drive", RemoteDestinationLogic.rootPath("drive"))
        assertEquals("drive/folder", RemoteDestinationLogic.displayPath("//drive/folder"))
        assertEquals("/absolute", RemoteDestinationLogic.displayPath("/absolute"))
    }

    @Test
    fun restoredPathBuildsAncestorStack() {
        assertEquals(emptyList<String>(), RemoteDestinationLogic.buildPathStack("drive", "//drive"))
        assertEquals(listOf("//drive"), RemoteDestinationLogic.buildPathStack("drive", "//drive/folder"))
        assertEquals(
            listOf("//drive", "//drive/a", "//drive/a/b"),
            RemoteDestinationLogic.buildPathStack("drive", "//drive/a/b/c"),
        )
        assertEquals(emptyList<String>(), RemoteDestinationLogic.buildPathStack("drive", "//other/a"))
    }

    @Test
    fun previousDirectoryLabelsMatchLegacyPathText() {
        assertEquals("drive", RemoteDestinationLogic.previousLabelForDirectory("//drive"))
        assertEquals("drive/a", RemoteDestinationLogic.previousLabelForDirectory("//drive/a"))
        assertNull(RemoteDestinationLogic.previousLabelForDirectory("//"))
        assertNull(RemoteDestinationLogic.previousLabel(emptyList()))
        assertEquals(
            "drive/a",
            RemoteDestinationLogic.previousLabel(listOf("//drive", "//drive/a")),
        )
    }

    @Test
    fun newFolderPathPreservesRootAndNestedInputBehavior() {
        assertNull(RemoteDestinationLogic.newFolderPath("drive", "//drive", "   "))
        assertEquals(" new folder ", RemoteDestinationLogic.newFolderPath("drive", "//drive", " new folder "))
        assertEquals(
            "//drive/a/child",
            RemoteDestinationLogic.newFolderPath("drive", "//drive/a", "child"),
        )
        assertEquals(
            "/child",
            RemoteDestinationLogic.newFolderPath("drive", "//drive", "child", startAtRoot = true),
        )
        assertEquals(
            "//drive/a/child",
            RemoteDestinationLogic.newFolderPath("drive", "//drive/a", "child", startAtRoot = true),
        )
        assertEquals(
            "child",
            RemoteDestinationLogic.newFolderPath("drive", "//drive", "child", startAtRoot = false),
        )
    }

    @Test
    fun sortOrderMatchesLegacyRemoteComparators() {
        assertEquals(
            listOf("dir2", "zeta", "Alpha", "beta"),
            sortedNames(SortOrder.ALPHA_ASCENDING),
        )
        assertEquals(
            listOf("zeta", "dir2", "beta", "Alpha"),
            sortedNames(SortOrder.ALPHA_DESCENDING),
        )
        assertEquals(
            listOf("dir2", "zeta", "Alpha", "beta"),
            sortedNames(SortOrder.MOD_TIME_DESCENDING),
        )
        assertEquals(
            listOf("zeta", "dir2", "beta", "Alpha"),
            sortedNames(SortOrder.MOD_TIME_ASCENDING),
        )
        assertEquals(
            listOf("dir2", "zeta", "Alpha", "beta"),
            sortedNames(SortOrder.SIZE_ASCENDING),
        )
        assertEquals(
            listOf("dir2", "zeta", "beta", "Alpha"),
            sortedNames(SortOrder.SIZE_DESCENDING),
        )
        assertEquals(
            listOf("zeta", "dir2", "beta", "Alpha"),
            sortedNames(99),
        )
        assertEquals(
            listOf("beta", "zeta", "Alpha", "dir2"),
            items.map { it.name },
        )
    }
}
