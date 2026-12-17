package ca.pkay.rcloneexplorer.ui

import android.os.Bundle
import android.util.Base64
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFolderPickerStateTest {
    private val remote = RemoteItem("drive", "drive")

    private fun file(
        name: String,
        path: String,
        isDir: Boolean = false,
    ) = FileItem(
        remote,
        path,
        name,
        10,
        "2026-06-01T00:00:00Z",
        "text/plain",
        isDir,
        false,
    )

    @Test
    fun initialPathsNormalizeToCanonicalRemotePaths() {
        assertEquals("//drive", RemoteFolderPickerLogic.normalizePath("drive", null))
        assertEquals("//drive", RemoteFolderPickerLogic.normalizePath("drive", ""))
        assertEquals("//drive", RemoteFolderPickerLogic.normalizePath("drive", "/"))
        assertEquals("//drive", RemoteFolderPickerLogic.normalizePath("drive", "///"))
        assertEquals("//drive/folder", RemoteFolderPickerLogic.normalizePath("drive", "/folder"))
        assertEquals("//drive/folder", RemoteFolderPickerLogic.normalizePath("drive", "/drive/folder"))
        assertEquals("//drive/folder", RemoteFolderPickerLogic.normalizePath("drive", "//drive/folder"))
        assertEquals("//drive/folder", RemoteFolderPickerLogic.normalizePath("drive", "drive/folder"))
        assertEquals("//drive/folder", RemoteFolderPickerLogic.normalizePath("drive", "//drive//folder/"))
        assertEquals(
            "//drive/drive/child",
            RemoteFolderPickerLogic.normalizePath("drive", "/drive/drive/child"),
        )
    }

    @Test
    fun relativeListingPathsKeepRemoteNamedChildrenDistinctFromRoot() {
        assertEquals("//drive", RemoteFolderPickerLogic.canonicalPath("drive", "//drive"))
        assertEquals("//drive/drive", RemoteFolderPickerLogic.canonicalPath("drive", "drive"))
        assertEquals("//drive/folder/child", RemoteFolderPickerLogic.canonicalPath("drive", "folder/child"))
        assertEquals(
            "//drive/folder/child",
            RemoteFolderPickerLogic.canonicalPath("drive", "//drive/folder/child/"),
        )
    }

    @Test
    fun rcloneListingAndMkdirPathsUseLegacyRelativeForm() {
        assertEquals("//drive", RemoteFolderPickerLogic.listingPath("drive", "//drive"))
        assertEquals("folder", RemoteFolderPickerLogic.listingPath("drive", "//drive/folder"))
        assertEquals("folder/child", RemoteFolderPickerLogic.listingPath("drive", "//drive/folder/child"))
        assertEquals("child", RemoteFolderPickerLogic.makeDirectoryPath("drive", "//drive/child"))
        assertEquals(
            "folder/child",
            RemoteFolderPickerLogic.makeDirectoryPath("drive", "//drive/folder/child"),
        )
        assertEquals(
            "/child",
            RemoteFolderPickerLogic.makeDirectoryPath("drive", "//drive/child", startAtRoot = true),
        )
        assertEquals(
            "/folder/child",
            RemoteFolderPickerLogic.makeDirectoryPath(
                "drive",
                "//drive/folder/child",
                startAtRoot = true,
            ),
        )
    }

    @Test
    fun resultPathPreservesLegacySelectionContract() {
        fun legacyConfirmSelection(currentPath: String): String {
            var target = "/" + currentPath
            if (target.startsWith("///")) {
                target = target.replace("//", "")
            }
            return target
        }

        val legacyRoot = legacyConfirmSelection("//drive")
        assertEquals("/drive", legacyRoot)
        assertEquals("/drive", RemoteFolderPickerLogic.resultPath("drive", "//drive"))
        assertEquals("/drive", RemoteFolderPickerLogic.resultPath("drive", "//drive/"))

        assertEquals(
            legacyConfirmSelection("folder"),
            RemoteFolderPickerLogic.resultPath("drive", "//drive/folder"),
        )
        assertEquals("/folder", RemoteFolderPickerLogic.resultPath("drive", "//drive/folder"))
        assertEquals("/folder", RemoteFolderPickerLogic.resultPath("drive", "//drive/folder/"))
        assertEquals(
            legacyConfirmSelection("folder/sub"),
            RemoteFolderPickerLogic.resultPath("drive", "//drive/folder/sub"),
        )
        assertEquals("/folder/sub", RemoteFolderPickerLogic.resultPath("drive", "//drive/folder/sub"))
        assertEquals(
            legacyConfirmSelection("a/b/c/d"),
            RemoteFolderPickerLogic.resultPath("drive", "//drive/a/b/c/d"),
        )
        assertEquals("/a/b/c/d", RemoteFolderPickerLogic.resultPath("drive", "//drive/a/b/c/d/"))
    }

    @Test
    fun resultPathDisambiguatesSameNamedChildFromLegacyRoot() {
        assertEquals("/drive", RemoteFolderPickerLogic.resultPath("drive", "//drive"))
        assertEquals("//drive/drive", RemoteFolderPickerLogic.resultPath("drive", "//drive/drive"))
        assertEquals("//drive/drive", RemoteFolderPickerLogic.resultPath("drive", "//drive/drive/"))
        assertEquals(
            "//drive/drive/child",
            RemoteFolderPickerLogic.resultPath("drive", "//drive/drive/child"),
        )
        // Non-colliding nested paths keep the legacy relative result contract.
        assertEquals("/folder", RemoteFolderPickerLogic.resultPath("drive", "//drive/folder"))

        assertEquals("/storage", RemoteFolderPickerLogic.resultPath("storage", "//storage"))
        assertEquals("//storage/storage", RemoteFolderPickerLogic.resultPath("storage", "//storage/storage"))
        assertEquals(
            "//storage/storage/child",
            RemoteFolderPickerLogic.resultPath("storage", "//storage/storage/child"),
        )
        assertEquals("/folder", RemoteFolderPickerLogic.resultPath("storage", "//storage/folder"))
        assertTrue(
            RemoteFolderPickerLogic.resultPath("drive", "//drive") !=
                RemoteFolderPickerLogic.resultPath("drive", "//drive/drive"),
        )
    }

    @Test
    fun pickerResultsRoundTripBackToCanonicalPaths() {
        for (remoteName in listOf("drive", "storage")) {
            val canonicalPaths =
                listOf(
                    "//$remoteName",
                    "//$remoteName/$remoteName",
                    "//$remoteName/folder",
                    "//$remoteName/folder/child",
                    "//$remoteName/$remoteName/child",
                )
            for (canonical in canonicalPaths) {
                val result = RemoteFolderPickerLogic.resultPath(remoteName, canonical)
                val roundTrip = RemoteFolderPickerLogic.normalizePath(remoteName, result)
                assertEquals("$remoteName $canonical via $result", canonical, roundTrip)
            }
        }
    }

    @Test
    fun canonicalListingAndResultPathsPreserveRealWhitespaceNames() {
        assertEquals("//drive/photo ", RemoteFolderPickerLogic.canonicalPath("drive", "photo "))
        assertEquals(
            "//drive/folder /child ",
            RemoteFolderPickerLogic.canonicalPath("drive", "//drive/folder /child "),
        )
        assertEquals("/photo ", RemoteFolderPickerLogic.resultPath("drive", "//drive/photo ", true))
        assertEquals(
            "/drive /nested ",
            RemoteFolderPickerLogic.resultPath("drive", "//drive/drive /nested ", true),
        )
        assertEquals(
            "//drive/drive /nested ",
            RemoteFolderPickerLogic.normalizePath("drive", "/drive /nested "),
        )
        assertEquals(
            "//drive/photo ",
            RemoteFolderPickerLogic.normalizePath("drive", "/photo "),
        )
        assertEquals("photo ", RemoteFolderPickerLogic.listingPath("drive", "//drive/photo "))
    }

    @Test
    fun newFolderPathIsCanonicalAndIgnoresBlankNames() {
        assertNull(RemoteFolderPickerLogic.newFolderPath("drive", "//drive", "   "))
        assertEquals(
            "//drive/child",
            RemoteFolderPickerLogic.newFolderPath("drive", "//drive", "child"),
        )
        assertEquals(
            "//drive/folder/ child ",
            RemoteFolderPickerLogic.newFolderPath("drive", "//drive/folder", " child "),
        )
    }

    @Test
    fun breadcrumbsAndPathStackFollowCanonicalPath() {
        assertEquals(emptyList<String>(), RemoteFolderPickerLogic.buildPathStack("drive", "//drive"))
        assertEquals(
            listOf("//drive"),
            RemoteFolderPickerLogic.buildPathStack("drive", "//drive/folder"),
        )
        assertEquals(
            listOf("//drive", "//drive/a", "//drive/a/b"),
            RemoteFolderPickerLogic.buildPathStack("drive", "//drive/a/b/c"),
        )
        assertEquals(
            listOf(
                RemoteFolderPickerBreadcrumb("My Drive", "//drive"),
                RemoteFolderPickerBreadcrumb("a", "//drive/a"),
                RemoteFolderPickerBreadcrumb("b", "//drive/a/b"),
            ),
            RemoteFolderPickerLogic.breadcrumbs("drive", "My Drive", "//drive/a/b"),
        )
    }

    @Test
    fun thumbnailServerParamsUseUrlSafeAuthAndPreferredPortWithFallback() {
        var requestedPort: Int? = null
        var requestedFallback: Boolean? = null
        val params =
            RemoteFolderPickerThumbnailParams.create(
                allocatePort = { port, fallback ->
                    requestedPort = port
                    requestedFallback = fallback
                    34567
                },
                randomBytes = { bytes -> bytes.fill(0xAB.toByte()) },
            )

        assertEquals(29179, requestedPort)
        assertEquals(true, requestedFallback)
        assertEquals(34567, params.port)
        assertEquals(22, params.auth.length)
        assertTrue(params.auth.none { it == '=' || it == '+' || it == '/' })
        val decoded = Base64.decode(params.auth, Base64.URL_SAFE or Base64.NO_PADDING)
        assertEquals(16, decoded.size)
        assertTrue(decoded.all { it == 0xAB.toByte() })
    }

    @Test
    fun savedStateBundleRestoresPathContentSearchSelectionAndTrimmedContent() {
        val folder = file("folder", "folder", isDir = true)
        val photo = file("photo.txt", "folder/photo.txt")
        val snapshot =
            RemoteFolderPickerSnapshot(
                path = "//drive/folder",
                items = listOf(folder, photo),
                searchMode = true,
                searchString = "ph",
                selectedItems = listOf(photo),
                startAtRoot = true,
            )
        val outState = Bundle()
        RemoteFolderPickerStateBundle.write(outState, snapshot)

        val restored = RemoteFolderPickerStateBundle.read(outState)
        assertNotNull(restored)
        assertEquals("//drive/folder", restored?.path)
        assertEquals(listOf(folder, photo), restored?.items)
        assertTrue(restored?.searchMode == true)
        assertEquals("ph", restored?.searchString)
        assertEquals(listOf(photo), restored?.selectedItems)
        assertEquals(true, restored?.startAtRoot)

        RemoteFolderPickerStateBundle.removeContent(outState)
        val withoutContent = RemoteFolderPickerStateBundle.read(outState)
        assertEquals("//drive/folder", withoutContent?.path)
        assertNull(withoutContent?.items)
        assertEquals("ph", withoutContent?.searchString)
        assertEquals(listOf(photo), withoutContent?.selectedItems)
    }
}
