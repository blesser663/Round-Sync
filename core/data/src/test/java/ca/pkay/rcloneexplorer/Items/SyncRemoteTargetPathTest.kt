@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemoteTargetPathTest {
    private fun target(
        path: String,
        rootMode: Boolean,
        remoteName: String = "drive",
    ): SyncRemoteTarget? = SyncRemoteTarget.fromStoredPath(remoteName, path, rootMode)

    @Test
    fun storedPickerPathsRebuildHomeAndRootTargetsWithExplicitRootMode() {
        val cases =
            listOf(
                Triple("/drive", false, SyncRemoteTarget.create("drive", false, emptyList())),
                Triple("/", true, SyncRemoteTarget.create("drive", true, emptyList())),
                Triple("/photos", false, SyncRemoteTarget.create("drive", false, listOf("photos"))),
                Triple("/photos", true, SyncRemoteTarget.create("drive", true, listOf("photos"))),
                Triple("//drive/drive", false, SyncRemoteTarget.create("drive", false, listOf("drive"))),
                Triple("//drive/drive", true, SyncRemoteTarget.create("drive", true, listOf("drive"))),
                Triple("/a/b", false, SyncRemoteTarget.create("drive", false, listOf("a", "b"))),
                Triple("/a/b", true, SyncRemoteTarget.create("drive", true, listOf("a", "b"))),
                Triple(
                    "//drive/drive/photos",
                    false,
                    SyncRemoteTarget.create("drive", false, listOf("drive", "photos")),
                ),
                Triple(
                    "//drive/drive/photos",
                    true,
                    SyncRemoteTarget.create("drive", true, listOf("drive", "photos")),
                ),
                Triple("//drive", false, SyncRemoteTarget.create("drive", false, emptyList())),
                Triple("//drive", true, SyncRemoteTarget.create("drive", true, emptyList())),
            )
        for ((path, rootMode, expected) in cases) {
            assertEquals("$path rootMode=$rootMode", expected, target(path, rootMode))
        }
    }

    @Test
    fun storedPathsPreserveRealFilenameWhitespace() {
        val cases =
            listOf(
                "/photo " to listOf("photo "),
                "/ spaced /trail " to listOf(" spaced ", "trail "),
                "//drive/photo " to listOf("photo "),
                "//drive/drive /nested " to listOf("drive ", "nested "),
            )
        for ((path, expectedSegments) in cases) {
            for (rootMode in listOf(false, true)) {
                assertEquals(
                    "$path rootMode=$rootMode",
                    SyncRemoteTarget.create("drive", rootMode, expectedSegments),
                    target(path, rootMode),
                )
            }
        }
    }

    @Test
    fun malformedStoredPathsFailClosed() {
        assertNull(target("", false, remoteName = ""))
        assertNull(target("/photos", false, remoteName = "drive/evil"))
        assertNull(target("//other/photos", false))
        assertNull(target("//drive/../outside", true))
        assertNull(target("/../outside", false))
        assertNull(target("/photos/./child", true))
    }

    @Test
    fun legacySftpPathsThatCannotEstablishIntentRequireReselection() {
        val ambiguous = listOf("/drive", "/photos", "/photos/child", "//drive", "//drive/drive", "//")
        for (path in ambiguous) {
            assertTrue(path, SyncRemoteTarget.legacySftpPathRequiresReselection(path))
        }
        val unambiguous = listOf("/", "", "photos", "photos/child", "drive/photos", " photo ")
        for (path in unambiguous) {
            assertFalse(path, SyncRemoteTarget.legacySftpPathRequiresReselection(path))
        }
    }
}
