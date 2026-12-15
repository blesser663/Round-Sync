package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareDestinationSavedStateTest {
    private val remote = RemoteItem("drive", "drive")

    private fun item(
        name: String,
        path: String,
        isDir: Boolean = false,
    ) = FileItem(remote, path, name, 0, "2026-06-01T00:00:00Z", "text/plain", isDir, false)

    @Test
    fun savedContentRestoresStateWithoutReload() {
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = "//drive/a/b",
                pathStack = listOf("//drive", "//drive/a"),
                items = listOf(item("child", "//drive/a/b/child", isDir = true)),
                sortOrder = SortOrder.MOD_TIME_DESCENDING,
                startAtRoot = true,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val restored =
            ShareDestinationSavedState.restore(
                bundle = outState,
                remoteName = "drive",
                defaultSortOrder = SortOrder.ALPHA_ASCENDING,
                defaultStartAtRoot = false,
                defaultToolbarTitle = "Fallback",
            )
        val initial = restored.initial
        assertEquals("//drive/a/b", initial.path)
        assertEquals(listOf("//drive", "//drive/a"), initial.pathStack)
        assertEquals(listOf("child"), initial.items.map { it.name })
        assertEquals(SortOrder.MOD_TIME_DESCENDING, initial.sortOrder)
        assertTrue(initial.startAtRoot)
        assertFalse(initial.loadDirectory)
        assertEquals("Remotes", restored.toolbarTitle)
    }

    @Test
    fun oversizedContentIsDroppedSoDestinationReloads() {
        val basePath = "//drive/" + "a".repeat(200)
        val items =
            (0 until 2000).map { index ->
                item("file-$index", "$basePath/file-$index")
            }
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = basePath,
                pathStack = listOf("//drive"),
                items = items,
                sortOrder = SortOrder.ALPHA_ASCENDING,
                startAtRoot = false,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val restored =
            ShareDestinationSavedState.restore(
                bundle = outState,
                remoteName = "drive",
                defaultSortOrder = SortOrder.ALPHA_ASCENDING,
                defaultStartAtRoot = false,
                defaultToolbarTitle = "Fallback",
            )
        assertTrue(restored.initial.items.isEmpty())
        assertTrue(restored.initial.loadDirectory)
        assertEquals(basePath, restored.initial.path)
        assertEquals(listOf("//drive"), restored.initial.pathStack)
    }

    @Test
    fun missingStackAndValuesUseDefaultsAndDeriveAncestorsLater() {
        val restored =
            ShareDestinationSavedState.restore(
                bundle = Bundle(),
                remoteName = "drive",
                defaultSortOrder = SortOrder.SIZE_ASCENDING,
                defaultStartAtRoot = true,
                defaultToolbarTitle = "Remotes",
            )
        val initial = restored.initial
        assertEquals("//drive", initial.path)
        assertNull(initial.pathStack)
        assertEquals(SortOrder.SIZE_ASCENDING, initial.sortOrder)
        assertTrue(initial.startAtRoot)
        assertTrue(initial.loadDirectory)
        assertEquals("Remotes", restored.toolbarTitle)
    }
}
