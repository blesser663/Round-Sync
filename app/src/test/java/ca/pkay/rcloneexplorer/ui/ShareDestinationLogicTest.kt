package ca.pkay.rcloneexplorer.ui

import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.feature.explorer.ExplorerItem
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareDestinationLogicTest {
    private data class TestItem(
        override val name: String,
        override val size: Long = 0,
        override val modTime: Long = 0,
        override val isDir: Boolean = false,
    ) : ExplorerItem

    private fun sampleItems() =
        listOf(
            TestItem("b", size = 20, modTime = 10),
            TestItem("a", size = 30, modTime = 30),
            TestItem("c", size = 10, modTime = 20),
        )

    @Test
    fun rootPathStackAndBreadcrumbsMatchRelativeRcloneListingPaths() {
        assertEquals("//drive", ShareDestinationLogic.rootPath("drive"))
        assertEquals(emptyList<String>(), ShareDestinationLogic.buildPathStack("drive", "//drive"))
        assertEquals(
            listOf("//drive", "photos", "photos/2024"),
            ShareDestinationLogic.buildPathStack("drive", "photos/2024/spring"),
        )
        assertEquals(
            listOf(
                ShareBreadcrumb("drive", "//drive"),
                ShareBreadcrumb("photos", "photos"),
                ShareBreadcrumb("2024", "photos/2024"),
            ),
            ShareDestinationLogic.breadcrumbs("drive", "photos/2024"),
        )
        assertEquals(
            listOf(ShareBreadcrumb("drive", "//drive")),
            ShareDestinationLogic.breadcrumbs("drive", "//drive"),
        )
    }

    @Test
    fun rootPrefixedAndLeadingSlashPathsNormalizeForBreadcrumbs() {
        assertEquals("photos/2024", ShareDestinationLogic.normalizePath("drive", "//drive/photos/2024"))
        assertEquals(
            listOf(
                ShareBreadcrumb("drive", "//drive"),
                ShareBreadcrumb("photos", "photos"),
                ShareBreadcrumb("2024", "photos/2024"),
            ),
            ShareDestinationLogic.breadcrumbs("drive", "//drive/photos/2024"),
        )
        assertEquals(
            listOf("//drive", "photos"),
            ShareDestinationLogic.buildPathStack("drive", "//drive/photos/2024"),
        )
        assertEquals("/photos/2024", ShareDestinationLogic.normalizePath("drive", "/photos/2024"))
        assertEquals(
            listOf(
                ShareBreadcrumb("drive", "//drive"),
                ShareBreadcrumb("photos", "/photos"),
                ShareBreadcrumb("2024", "/photos/2024"),
            ),
            ShareDestinationLogic.breadcrumbs("drive", "/photos/2024"),
        )
        assertEquals(
            listOf("//drive", "/photos", "/photos/2024"),
            ShareDestinationLogic.buildPathStack("drive", "/photos/2024/spring"),
        )
    }

    @Test
    fun freshStateWaitsForSftpGoToChoiceOnlyWithoutDefaultPreference() {
        val fresh =
            ShareDestinationLogic.freshInitialState(
                remoteName = "sftp",
                isSftp = true,
                goToDefaultSet = false,
                sortOrder = SortOrder.ALPHA_ASCENDING,
                startAtRoot = false,
            )
        assertEquals("//sftp", fresh.path)
        assertFalse(fresh.loadDirectory)

        val defaulted =
            ShareDestinationLogic.freshInitialState(
                remoteName = "sftp",
                isSftp = true,
                goToDefaultSet = true,
                sortOrder = SortOrder.ALPHA_ASCENDING,
                startAtRoot = true,
            )
        assertTrue(defaulted.loadDirectory)

        val nonSftp =
            ShareDestinationLogic.freshInitialState(
                remoteName = "drive",
                isSftp = false,
                goToDefaultSet = false,
                sortOrder = SortOrder.ALPHA_ASCENDING,
                startAtRoot = false,
            )
        assertTrue(nonSftp.loadDirectory)
    }

    @Test
    fun newFolderPathPreservesRootAndNestedInputBehavior() {
        assertNull(ShareDestinationLogic.newFolderPath("drive", "//drive", "   "))
        assertEquals(" child ", ShareDestinationLogic.newFolderPath("drive", "//drive", " child "))
        assertEquals(
            "photos/child",
            ShareDestinationLogic.newFolderPath("drive", "photos", "child"),
        )
        assertEquals(
            "photos/2024/child",
            ShareDestinationLogic.newFolderPath("drive", "//drive/photos/2024", "child"),
        )
        assertEquals(
            "/child",
            ShareDestinationLogic.newFolderPath("drive", "//drive", "child", startAtRoot = true),
        )
        assertEquals(
            "photos/child",
            ShareDestinationLogic.newFolderPath("drive", "photos", "child", startAtRoot = true),
        )
        assertEquals(
            "child",
            ShareDestinationLogic.newFolderPath("drive", "//drive", "child", startAtRoot = false),
        )
    }

    @Test
    fun legacySortTokenFlipsDateAndSizeDirections() {
        val dateDescending = ShareDestinationLogic.sortByLegacyToken(sampleItems(), SortOrder.MOD_TIME_DESCENDING)
        assertEquals(SortOrder.MOD_TIME_ASCENDING, dateDescending.second)
        assertEquals(listOf("a", "c", "b"), dateDescending.first.map { it.name })

        val dateAscending = ShareDestinationLogic.sortByLegacyToken(sampleItems(), SortOrder.MOD_TIME_ASCENDING)
        assertEquals(SortOrder.MOD_TIME_DESCENDING, dateAscending.second)
        assertEquals(listOf("b", "c", "a"), dateAscending.first.map { it.name })

        val sizeDescending = ShareDestinationLogic.sortByLegacyToken(sampleItems(), SortOrder.SIZE_DESCENDING)
        assertEquals(SortOrder.SIZE_ASCENDING, sizeDescending.second)
        assertEquals(listOf("a", "b", "c"), sizeDescending.first.map { it.name })

        val alpha = ShareDestinationLogic.sortByLegacyToken(sampleItems(), SortOrder.ALPHA_ASCENDING)
        assertEquals(SortOrder.ALPHA_ASCENDING, alpha.second)
        assertEquals(listOf("a", "b", "c"), alpha.first.map { it.name })
        assertEquals(listOf("b", "a", "c"), sampleItems().map { it.name })
    }

    @Test
    fun dialogSelectionMapsFieldAndDirectionToLegacyToken() {
        val sizeResult =
            ShareDestinationLogic.sortByDialogSelection(
                sampleItems(),
                R.id.radio_sort_size,
                R.id.radio_sort_descending,
            )
        assertEquals(SortOrder.SIZE_DESCENDING, sizeResult.second)
        assertEquals(listOf("a", "b", "c"), sizeResult.first.map { it.name })

        val dateResult =
            ShareDestinationLogic.sortByDialogSelection(
                sampleItems(),
                R.id.radio_sort_date,
                R.id.radio_sort_ascending,
            )
        assertEquals(SortOrder.MOD_TIME_ASCENDING, dateResult.second)
        assertEquals(listOf("b", "c", "a"), dateResult.first.map { it.name })

        val invalid =
            ShareDestinationLogic.sortByDialogSelection(
                sampleItems(),
                0,
                R.id.radio_sort_ascending,
            )
        assertNull(invalid.second)
        assertEquals(listOf("b", "a", "c"), invalid.first.map { it.name })
    }
}
