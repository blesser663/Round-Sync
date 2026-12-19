package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectorySlotCacheTest {
    private fun item(
        path: String,
        name: String = path.substringAfterLast('/'),
        size: Long = 1L,
    ): ListItem =
        ListItem().apply {
            this.path = path
            this.name = name
            mimeType = "text/plain"
            this.size = size
            lastModified = 100L
            isDir = false
        }

    private fun request(
        key: String = "remote:/",
        path: String = "",
        uri: String = "content://test/root",
    ): ProviderDirectoryLoader.Request =
        ProviderDirectoryLoader.Request(
            key = key,
            remoteName = "remote",
            path = path,
            notificationUri = Uri.parse(uri),
        )

    @Test
    fun waiterReferenceCountsRemoveOnlyAfterLastRegistration() {
        val cache = DirectorySlotCache(VirtualFileState(), ProviderDirectoryLoader.CacheLimits())
        val slot = DirectorySlot(1L, "remote")
        val uri = Uri.parse("content://test/waiter")

        slot.addWaiter(uri)
        slot.addWaiter(uri)
        slot.removeWaiter(uri)
        assertEquals(1, slot.waiters[uri])

        slot.removeWaiter(uri)
        assertNull(slot.waiters[uri])
        slot.removeWaiter(uri)
        assertTrue(slot.waiters.isEmpty())
    }

    @Test
    fun trimRemovesLeastRecentlyUsedSlotAndItsCachedItemsButKeepsStickyItems() {
        val state = VirtualFileState()
        val cache =
            DirectorySlotCache(
                state,
                ProviderDirectoryLoader.CacheLimits(maxSlots = 1, maxCachedItems = 10),
            )
        val oldItem = item("old/file.txt")
        val sticky = item("old/sticky.txt").apply { name = "sticky.txt" }
        state.put("remote:/old/file.txt", oldItem, CACHED)
        state.put("remote:/old/sticky.txt", sticky, STICKY)
        cache.locked {
            val oldSlot = cache.slotForRequestLocked(request(key = "remote:/old", path = "old"))
            cache.touchLocked(oldSlot)
            cache.setSlotItemsLocked(oldSlot, listOf(oldItem))
            val newSlot = cache.slotForRequestLocked(request(key = "remote:/new", path = "new"))
            cache.touchLocked(newSlot)
            cache.trimLocked()
        }

        assertNull(state.get("remote:/old/file.txt").item)
        assertSame(sticky, state.get("remote:/old/sticky.txt").item)
        assertTrue(cache.locked { cache.slotForKeyLocked("remote:/old") == null })
        assertNotNull(cache.locked { cache.slotForKeyLocked("remote:/new") })
    }

    @Test
    fun trimSkipsProtectedAndLoadingSlots() {
        val state = VirtualFileState()
        val cache = DirectorySlotCache(state, ProviderDirectoryLoader.CacheLimits(maxSlots = 1))
        val first = item("first/a.txt")
        val second = item("second/b.txt")
        cache.locked {
            val protectedSlot = cache.slotForRequestLocked(request(key = "remote:/first", path = "first"))
            cache.touchLocked(protectedSlot)
            cache.setSlotItemsLocked(protectedSlot, listOf(first))
            val loadingSlot = cache.slotForRequestLocked(request(key = "remote:/second", path = "second"))
            loadingSlot.loading = true
            cache.touchLocked(loadingSlot)
            cache.setSlotItemsLocked(loadingSlot, listOf(second))
            cache.trimLocked(protectedKey = "remote:/first")
        }

        assertNotNull(cache.locked { cache.slotForKeyLocked("remote:/first") })
        assertNotNull(cache.locked { cache.slotForKeyLocked("remote:/second") })
    }

    @Test
    fun findInReadySlotPutsCachedItemAfterBeforeHook() {
        val state = VirtualFileState()
        val cache = DirectorySlotCache(state, ProviderDirectoryLoader.CacheLimits())
        val cached = item("dir/file.txt")
        val key = "remote:/dir/file.txt"
        cache.locked {
            val slot = cache.slotForRequestLocked(request(key = "remote:/dir", path = "dir"))
            cache.setSlotItemsLocked(slot, listOf(cached))
        }
        var hookCalled = false
        val result =
            cache.findInReadySlot(
                parent = "remote:/dir",
                canonical = key,
                remoteName = "remote",
                childName = "file.txt",
            ) {
                hookCalled = true
                assertNull(state.get(key).item)
            }

        assertSame(cached, result)
        assertTrue(hookCalled)
        assertSame(cached, state.get(key).item)
        assertEquals(CACHED, state.get(key).getFlags())
    }

    @Test
    fun clearCacheCollectsWaitersAndClearsCachedStateOnly() {
        val state = VirtualFileState()
        val cache = DirectorySlotCache(state, ProviderDirectoryLoader.CacheLimits())
        val cached = item("file.txt")
        val sticky = item("sticky.txt")
        state.put("remote:/file.txt", cached, CACHED)
        state.put("remote:/sticky.txt", sticky, STICKY)
        val waiterUri = Uri.parse("content://test/pending")
        val blockingWaiter = BlockingWaiter(waiterUri)
        cache.locked {
            val slot = cache.slotForRequestLocked(request(key = "remote:/", uri = waiterUri.toString()))
            slot.loading = true
            cache.setSlotItemsLocked(slot, listOf(cached))
            slot.addWaiter(waiterUri)
            slot.blockingWaiters.add(blockingWaiter)
        }

        val invalidation = cache.clearCache()

        val update = invalidation.pendingUpdates.single()
        assertEquals("remote:/", update.key)
        assertEquals(setOf(waiterUri), update.notificationUris)
        assertEquals(listOf(blockingWaiter), invalidation.pendingWaiters)
        assertNull(state.get("remote:/file.txt").item)
        assertSame(sticky, state.get("remote:/sticky.txt").item)
        assertFalse(cache.locked { cache.slotForKeyLocked("remote:/") != null })
    }
}
