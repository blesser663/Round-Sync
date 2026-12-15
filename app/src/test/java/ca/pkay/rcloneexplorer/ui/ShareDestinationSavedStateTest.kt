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

    private fun restore(
        bundle: Bundle,
        defaultSortOrder: Int = SortOrder.ALPHA_ASCENDING,
        defaultStartAtRoot: Boolean = false,
        defaultToolbarTitle: String? = "Fallback",
    ) = ShareDestinationSavedState.restore(
        bundle = bundle,
        remoteName = "drive",
        defaultSortOrder = defaultSortOrder,
        defaultStartAtRoot = defaultStartAtRoot,
        defaultToolbarTitle = defaultToolbarTitle,
    )

    @Test
    fun savedContentRestoresStateWithoutReload() {
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = "photos/2024",
                pathStack = listOf("//drive", "photos"),
                items = listOf(item("child", "photos/2024/child", isDir = true)),
                initialized = true,
                sortOrder = SortOrder.MOD_TIME_DESCENDING,
                startAtRoot = true,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val restored = restore(outState, defaultToolbarTitle = "Fallback")
        val initial = restored.initial
        assertEquals("photos/2024", initial.path)
        assertEquals(listOf("//drive", "photos"), initial.pathStack)
        assertEquals(listOf("child"), initial.items.map { it.name })
        assertEquals(SortOrder.MOD_TIME_DESCENDING, initial.sortOrder)
        assertTrue(initial.startAtRoot)
        assertTrue(initial.initialized)
        assertFalse(initial.loadDirectory)
        assertEquals("Remotes", restored.toolbarTitle)
    }

    @Test
    fun emptyLoadedDirectoryRestoresWithoutReload() {
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = "empty",
                pathStack = listOf("//drive"),
                items = emptyList(),
                loading = false,
                initialized = true,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val initial = restore(outState).initial
        assertEquals("empty", initial.path)
        assertTrue(initial.initialized)
        assertFalse(initial.items.isNotEmpty())
        assertFalse(initial.loadDirectory)
    }

    @Test
    fun pendingSftpGoToChoiceRestoresWithoutLoadingBehindDialog() {
        val state =
            ShareDestinationUiState(
                remoteName = "sftp",
                currentPath = "//sftp",
                pathStack = emptyList(),
                items = emptyList(),
                loading = false,
                initialized = false,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val initial = restore(outState).initial
        assertEquals("//sftp", initial.path)
        assertFalse(initial.initialized)
        assertFalse(initial.loadDirectory)
    }

    @Test
    fun inFlightRefreshRestoresLoadingAndKeepsVisibleContent() {
        val state =
            ShareDestinationUiState(
                remoteName = "drive",
                currentPath = "photos",
                pathStack = listOf("//drive"),
                items = listOf(item("one.txt", "photos/one.txt")),
                loading = true,
                initialized = true,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val initial = restore(outState).initial
        assertTrue(initial.loadDirectory)
        assertTrue(initial.initialized)
        assertEquals(listOf("one.txt"), initial.items.map { it.name })
    }

    @Test
    fun oversizedContentIsDroppedSoDestinationReloads() {
        val basePath = "a".repeat(200)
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
                initialized = true,
                sortOrder = SortOrder.ALPHA_ASCENDING,
                startAtRoot = false,
            )
        val outState = Bundle()
        ShareDestinationSavedState.save(outState, state, "Remotes")

        val initial = restore(outState).initial
        assertTrue(initial.items.isEmpty())
        assertTrue(initial.loadDirectory)
        assertFalse(initial.initialized)
        assertEquals(basePath, initial.path)
        assertEquals(listOf("//drive"), initial.pathStack)
    }

    @Test
    fun missingStackAndValuesUseDefaultsAndDeriveAncestorsLater() {
        val restored =
            restore(
                bundle = Bundle(),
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
        assertFalse(initial.initialized)
        assertEquals("Remotes", restored.toolbarTitle)
    }

    @Test
    fun legacyRootPrefixedSavedPathAndStackNormalizeToRelativePaths() {
        val bundle = Bundle()
        bundle.putString("ca.pkay.rcexplorer.ShareFragment.SAVED_PATH", "//drive/photos/2024")
        bundle.putStringArrayList(
            "ca.pkay.rcexplorer.ShareFragment.SAVED_PATH_STACK",
            arrayListOf("//drive", "//drive/photos"),
        )
        bundle.putBoolean("ca.pkay.rcexplorer.ShareFragment.SAVED_INITIALIZED", true)
        bundle.putBoolean("ca.pkay.rcexplorer.ShareFragment.SAVED_LOADING", false)
        bundle.putParcelableArrayList(
            "ca.pkay.rcexplorer.ShareFragment.SAVED_CONTENT",
            arrayListOf(item("child", "//drive/photos/2024/child")),
        )

        val initial = restore(bundle).initial
        assertEquals("photos/2024", initial.path)
        assertEquals(listOf("//drive", "photos"), initial.pathStack)
        assertFalse(initial.loadDirectory)
    }
}
