package ca.pkay.rcloneexplorer.saf

import android.net.Uri
import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectoryLoadCompleterTest {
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
        key: String = "remote:/dir",
        path: String = "dir",
        uri: String = "content://test/root",
    ): ProviderDirectoryLoader.Request =
        ProviderDirectoryLoader.Request(
            key = key,
            remoteName = "remote",
            path = path,
            notificationUri = Uri.parse(uri),
        )

    @Test
    fun contentChangedIgnoresOrderingButDetectsFieldChanges() {
        val first = item("a.txt", size = 1L)
        val second = item("b.txt", size = 2L)
        val reordered = listOf(second, first)
        assertFalse(contentChanged(listOf(first, second), reordered))
        assertTrue(contentChanged(null, listOf(first)))
        assertTrue(contentChanged(listOf(first, second), listOf(item("a.txt", size = 3L), second)))
    }

    @Test
    fun completeSuccessMergesStickyChildrenAndReturnsBlockingSnapshot() {
        val state = VirtualFileState()
        val cache = DirectorySlotCache(state, ProviderDirectoryLoader.CacheLimits())
        val request = request(uri = "content://test/pending")
        val sticky = item("dir/new.txt")
        state.put("remote:/dir/new.txt", sticky, STICKY)
        val waiter = BlockingWaiter(request.notificationUri)
        val slot =
            cache.locked {
                val created = cache.slotForRequestLocked(request)
                created.loading = true
                created.addWaiter(request.notificationUri)
                created.blockingWaiters.add(waiter)
                created
            }
        val remoteItem = item("dir/existing.txt")
        val completer = DirectoryLoadCompleter(cache, state)

        val completion =
            completer.complete(
                LoadSpec(request, slot.id, slot.version),
                Result.success(listOf(remoteItem)),
            )

        assertFalse(completion.discarded)
        assertEquals(listOf(waiter), completion.pendingWaiters)
        val snapshot = completion.blockingSnapshot as ProviderDirectoryLoader.Snapshot.Ready
        assertEquals(setOf("existing.txt", "new.txt"), snapshot.items.map { it.name }.toSet())
        assertSame(sticky, state.get("remote:/dir/new.txt").item)
        assertSame(remoteItem, state.get("remote:/dir/existing.txt").item)
        val update = completion.pendingUpdates.single()
        assertTrue(update.changed)
        assertEquals(setOf(request.notificationUri), update.notificationUris)
        assertFalse(slot.loading)
    }

    @Test
    fun completeDiscardsStaleLoadSpecWithoutMutatingCache() {
        val state = VirtualFileState()
        val cache = DirectorySlotCache(state, ProviderDirectoryLoader.CacheLimits())
        val request = request()
        val slot =
            cache.locked {
                cache.slotForRequestLocked(request).also {
                    it.loading = true
                    it.version = 2L
                }
            }
        val completer = DirectoryLoadCompleter(cache, state)

        val completion =
            completer.complete(
                LoadSpec(request, slot.id, version = 1L),
                Result.success(listOf(item("dir/late.txt"))),
            )

        assertTrue(completion.discarded)
        assertTrue(completion.pendingUpdates.isEmpty())
        assertTrue(completion.pendingWaiters.isEmpty())
        assertNull(completion.blockingSnapshot)
        assertTrue(slot.loading)
        assertNull(state.get("remote:/dir/late.txt").item)
    }
}
