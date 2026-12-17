package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncRemoteTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTargetPolicyTest {
    private val remote = RemoteItem("photos", RemoteItem.SFTP, "sftp")

    @Test
    fun storedEphemeralTargetMustBeValidAndMatchRemote() {
        val valid = SyncRemoteTarget.create("photos", false, listOf("home"))
        assertTrue(SyncTargetPolicy.isStoredEphemeralTargetValid(valid, "photos"))
        assertFalse(SyncTargetPolicy.isStoredEphemeralTargetValid(null, "photos"))
        assertFalse(SyncTargetPolicy.isStoredEphemeralTargetValid(valid, "other"))
        assertFalse(
            SyncTargetPolicy.isStoredEphemeralTargetValid(
                valid.copy(version = 99),
                "photos",
            ),
        )
    }

    @Test
    fun legacyRootModeDetectsAbsolutePathsButAvoidsSftpAndCanonicalRoots() {
        assertTrue(SyncTargetPolicy.legacyRootMode("drive", "/", RemoteItem.GOOGLE_DRIVE))
        assertTrue(SyncTargetPolicy.legacyRootMode("drive", "/other/path", RemoteItem.GOOGLE_DRIVE))
        assertFalse(SyncTargetPolicy.legacyRootMode("drive", "//drive/path", RemoteItem.GOOGLE_DRIVE))
        assertFalse(SyncTargetPolicy.legacyRootMode("drive", "/drive", RemoteItem.GOOGLE_DRIVE))
        assertFalse(SyncTargetPolicy.legacyRootMode("drive", "/other", RemoteItem.SFTP))
        assertFalse(SyncTargetPolicy.legacyRootMode("drive", "relative", RemoteItem.GOOGLE_DRIVE))
    }

    @Test
    fun legacyRemoteTypeLookupOnlyNeededForAmbiguousSftpPaths() {
        assertTrue(SyncTargetPolicy.needsLegacyRemoteTypeLookup(0, "/home/user"))
        assertFalse(SyncTargetPolicy.needsLegacyRemoteTypeLookup(0, "/"))
        assertFalse(SyncTargetPolicy.needsLegacyRemoteTypeLookup(0, "relative"))
        assertFalse(SyncTargetPolicy.needsLegacyRemoteTypeLookup(RemoteItem.SFTP, "/home/user"))
    }

    @Test
    fun legacySftpDescendantRequiresReselection() {
        assertTrue(SyncTargetPolicy.legacySftpRequiresReselection(RemoteItem.SFTP, "/home"))
        assertFalse(SyncTargetPolicy.legacySftpRequiresReselection(RemoteItem.SFTP, "/"))
        assertFalse(SyncTargetPolicy.legacySftpRequiresReselection(RemoteItem.GOOGLE_DRIVE, "/home"))
        assertFalse(SyncTargetPolicy.legacySftpRequiresReselection(-1, "/home"))
    }

    @Test
    fun reconstructLegacyTargetUsesRootModeAndRejectsAmbiguousSftp() {
        val absolute =
            SyncTargetPolicy.reconstructLegacyTarget(
                remoteName = "drive",
                remotePath = "/other",
                remoteType = RemoteItem.GOOGLE_DRIVE,
            )
        assertEquals(listOf("other"), absolute?.relativeSegments)
        assertTrue(absolute?.rootMode == true)

        val home =
            SyncTargetPolicy.reconstructLegacyTarget(
                remoteName = "photos",
                remotePath = "home/photos",
                remoteType = RemoteItem.SFTP,
            )
        assertEquals(listOf("home", "photos"), home?.relativeSegments)
        assertFalse(home?.rootMode == true)

        assertNull(
            SyncTargetPolicy.reconstructLegacyTarget(
                remoteName = "photos",
                remotePath = "/home/photos",
                remoteType = RemoteItem.SFTP,
            ),
        )
        assertNull(SyncTargetPolicy.reconstructLegacyTarget("", "path", RemoteItem.LOCAL))
        assertNull(SyncTargetPolicy.reconstructLegacyTarget("photos", "path", null))
    }

    @Test
    fun persistentSftpTargetResolutionDistinguishesFallbackReselectionAndInvalid() {
        assertEquals(
            SyncTargetPolicy.PersistentSftpTarget.ReselectionRequired,
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "/home", null, "photos"),
        )
        assertEquals(
            SyncTargetPolicy.PersistentSftpTarget.LegacyFallback,
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "home", null, "photos"),
        )
        assertEquals(
            SyncTargetPolicy.PersistentSftpTarget.LegacyFallback,
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "/", null, "photos"),
        )

        val valid =
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "home/docs", false, "photos")
        assertTrue(valid is SyncTargetPolicy.PersistentSftpTarget.Valid)
        assertEquals(
            listOf("home", "docs"),
            (valid as SyncTargetPolicy.PersistentSftpTarget.Valid).target.relativeSegments,
        )

        assertEquals(
            SyncTargetPolicy.PersistentSftpTarget.Invalid,
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "home", false, "other"),
        )
        assertEquals(
            SyncTargetPolicy.PersistentSftpTarget.Invalid,
            SyncTargetPolicy.resolvePersistentSftpTarget(remote, "//other/path", false, "photos"),
        )
    }
}
