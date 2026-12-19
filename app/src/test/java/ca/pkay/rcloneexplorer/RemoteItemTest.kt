package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.remoteIconRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class RemoteItemTest {
    @Test
    fun mapsTypeStringsToRemoteTypes() {
        assertEquals(RemoteItem.GOOGLE_DRIVE, RemoteItem("remote", "drive").type)
        assertEquals(RemoteItem.WEBDAV, RemoteItem("remote", "webdav").type)
        assertEquals(RemoteItem.LOCAL, RemoteItem("remote", "local").type)
        assertEquals(RemoteItem.SAFW, RemoteItem("remote", "local-saf").type)
        assertEquals(RemoteItem.ALIAS, RemoteItem("remote", "alias").type)
        assertEquals(-1, RemoteItem("remote", "not-a-remote").type)
    }

    @Test
    fun setTypeUpdatesTypeAndTypeReadable() {
        val remote = RemoteItem("remote", "drive")
        remote.setType("local")
        assertEquals(RemoteItem.LOCAL, remote.type)
        assertEquals("local", remote.typeReadable)
    }

    @Test
    fun reportsCapabilitiesForRepresentativeTypes() {
        val drive = RemoteItem("drive", "drive")
        assertTrue(drive.hasTrashCan())
        assertTrue(drive.isOAuth())
        assertTrue(drive.isDirectoryModifiedTimeSupported())
        assertTrue(drive.hasLinkSupport())
        assertTrue(drive.hasSyncSupport())

        val dropbox = RemoteItem("dropbox", "dropbox")
        assertTrue(dropbox.isOAuth())
        assertFalse(dropbox.hasTrashCan())
        assertFalse(dropbox.isDirectoryModifiedTimeSupported())

        val pcloud = RemoteItem("pcloud", "pcloud")
        assertTrue(pcloud.hasTrashCan())
        assertTrue(pcloud.isOAuth())

        val s3 = RemoteItem("s3", "s3")
        assertFalse(s3.isOAuth())
        assertFalse(s3.hasTrashCan())
    }

    @Test
    fun localCryptAndSafRemotesHaveNoLinkSupport() {
        val local = RemoteItem("local", "local")
        assertFalse(local.hasLinkSupport())
        assertFalse(local.hasSyncSupport())

        val crypt = RemoteItem("crypt", "crypt")
        assertFalse(crypt.hasLinkSupport())
        assertTrue(crypt.hasSyncSupport())

        val saf = RemoteItem("saf", "local-saf")
        assertFalse(saf.hasLinkSupport())
        assertFalse(saf.hasSyncSupport())
        assertTrue(saf.isRemoteType(RemoteItem.SAFW))
    }

    @Test
    fun pathAliasesHaveNoLinkOrSyncSupport() {
        val alias = RemoteItem("alias", "alias")
        assertFalse(alias.isPathAlias)
        assertTrue(alias.hasLinkSupport())
        assertTrue(alias.hasSyncSupport())

        alias.setIsPathAlias(true)
        assertTrue(alias.isPathAlias)
        assertFalse(alias.hasLinkSupport())
        assertFalse(alias.hasSyncSupport())
    }

    @Test
    fun comparisonPutsPinnedRemotesFirst() {
        val pinned = RemoteItem("zulu", "local").pin(true)
        val unpinned = RemoteItem("alpha", "local")
        assertTrue(pinned.compareTo(unpinned) < 0)
        assertTrue(unpinned.compareTo(pinned) > 0)
    }

    @Test
    fun comparisonIsCaseInsensitiveByDisplayName() {
        val first = RemoteItem("alpha", "local")
        val second = RemoteItem("Bravo", "local")
        assertTrue(first.compareTo(second) < 0)
        assertTrue(second.compareTo(first) > 0)
        assertEquals(0, RemoteItem("Same", "local").compareTo(RemoteItem("same", "local")))
    }

    @Test
    fun equalityUsesNameAndType() {
        val first = RemoteItem("remote", "drive")
        val second = RemoteItem("remote", "drive")
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertNotEquals(first, RemoteItem("remote", "local"))
        assertNotEquals(first, RemoteItem("other", "drive"))
    }

    @Test
    fun deprecatedTypeConstructorUsesSameEquality() {
        val stringTyped = RemoteItem("remote", "drive")
        val intTyped = RemoteItem("remote", RemoteItem.GOOGLE_DRIVE, "drive")
        assertEquals(stringTyped, intTyped)
    }

    @Test
    fun remoteIconResolverMatchesInstanceIcon() {
        val drive = RemoteItem("drive", "drive")
        assertEquals(drive.getRemoteIcon(), remoteIconRes(drive.type))
        val crypt = RemoteItem("crypt", "crypt").setIsCrypt(true)
        assertEquals(crypt.getRemoteIcon(), remoteIconRes(RemoteItem.GOOGLE_DRIVE, true))
    }
}
