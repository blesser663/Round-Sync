package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.Items.RemoteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProviderRemoteCatalogTest {
    private fun remote(
        name: String,
        type: String = "drive",
    ): RemoteItem = RemoteItem(name, type)

    @Test
    fun reloadFiltersLocalAndSafRemotesAndReloadsOnlyOnConfigChanges() {
        val config = File.createTempFile("rclone-vcp-config", ".conf")
        try {
            config.writeText("[drive]\n")
            assertTrue(config.setLastModified(1_000_000L))
            var loads = 0
            val firstDrive = remote("drive")
            val catalog =
                ProviderRemoteCatalog(config) {
                    loads++
                    listOf(
                        firstDrive,
                        remote("local", "local"),
                        RemoteItem("saf", RemoteItem.SAFW, "saf"),
                    )
                }

            assertFalse(catalog.isInitialized)
            assertNull(catalog.find("drive"))
            assertTrue(catalog.reloadIfRequired())
            assertTrue(catalog.isInitialized)
            assertSame(firstDrive, catalog.find("drive"))
            assertEquals(setOf("drive"), catalog.remotes().keys)
            assertEquals(1, loads)
            assertNull(catalog.find("local"))

            assertFalse(catalog.reloadIfRequired())
            assertEquals(1, loads)
        } finally {
            config.delete()
        }
    }

    @Test
    fun changedKeysAreReportedAndRemovedRemotesAreEvicted() {
        val config = File.createTempFile("rclone-vcp-config", ".conf")
        try {
            assertTrue(config.setLastModified(1_000_000L))
            var remotes = listOf(remote("drive"), remote("photos"))
            val catalog = ProviderRemoteCatalog(config) { remotes }

            assertTrue(catalog.reloadIfRequired())
            assertEquals(setOf("drive", "photos"), catalog.keysSnapshot())

            assertTrue(config.setLastModified(2_000_000L))
            remotes = listOf(remote("drive"))
            assertTrue(catalog.reloadIfRequired())
            assertEquals(setOf("drive"), catalog.keysSnapshot())
            assertNull(catalog.find("photos"))

            assertTrue(config.setLastModified(3_000_000L))
            remotes = listOf(remote("drive"), remote("archive"))
            assertTrue(catalog.reloadIfRequired())
            assertEquals(setOf("drive", "archive"), catalog.keysSnapshot())

            assertTrue(config.setLastModified(4_000_000L))
            remotes = listOf(remote("drive"), remote("archive"))
            assertFalse(catalog.reloadIfRequired())
        } finally {
            config.delete()
        }
    }

    @Test
    fun configDeletionTriggersReload() {
        val config = File.createTempFile("rclone-vcp-config", ".conf")
        try {
            var remotes = listOf(remote("drive"))
            val catalog = ProviderRemoteCatalog(config) { remotes }
            assertTrue(catalog.reloadIfRequired())

            assertTrue(config.delete())
            remotes = emptyList()
            assertTrue(catalog.reloadIfRequired())
            assertTrue(catalog.remotes().isEmpty())
        } finally {
            config.delete()
        }
    }

    @Test
    fun generationAdvancesOnReloadEvenWhenKeysStayTheSame() {
        val config = File.createTempFile("rclone-vcp-config", ".conf")
        try {
            assertTrue(config.setLastModified(1_000_000L))
            val remotes = listOf(remote("drive"))
            val catalog = ProviderRemoteCatalog(config) { remotes }
            assertTrue(catalog.reloadIfRequired())
            val initialGeneration = catalog.generation
            assertTrue(initialGeneration > 0L)
            assertFalse(catalog.reloadIfRequired())
            assertEquals(initialGeneration, catalog.generation)

            assertTrue(config.setLastModified(2_000_000L))
            assertFalse(catalog.reloadIfRequired())
            assertTrue(catalog.generation > initialGeneration)
        } finally {
            config.delete()
        }
    }
}
