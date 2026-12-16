package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VirtualFileStateTest {
    private fun item(name: String) =
        ListItem().apply {
            this.name = name
            path = "/$name"
        }

    @Test
    fun stickyItemsAreNeitherEvictedNorRemovedByCacheClear() {
        val state = VirtualFileState()
        state.put("remote:new.txt", item("new.txt"), STICKY)
        state.put("remote:cached.txt", item("cached.txt"), CACHED)
        assertNotNull(state.get("remote:new.txt").item)
        state.clearCache()
        assertNotNull(state.get("remote:new.txt").item)
        assertNull(state.get("remote:cached.txt").item)
    }

    @Test
    fun removalDropsStickyOrCachedEntry() {
        val state = VirtualFileState()
        state.put("remote:sticky", item("sticky"), STICKY)
        state.put("remote:cached", item("cached"), CACHED)
        state.remove("remote:sticky")
        state.remove("remote:cached")
        assertNull(state.get("remote:sticky").item)
        assertNull(state.get("remote:cached").item)
    }

    @Test
    fun removalAfterStickyOverwriteDoesNotResurrectCachedItem() {
        val state = VirtualFileState()
        state.put("remote:file", item("old.txt"), CACHED)
        state.put("remote:file", item("new.txt"), STICKY)
        state.remove("remote:file")
        assertNull(state.get("remote:file").item)
    }

    @Test
    fun searchMatchesNameSubstringAcrossStickyAndCachedEntries() {
        val state = VirtualFileState()
        state.put("remote:photo", item("photo.jpg"), STICKY)
        state.put("remote:note", item("note.txt"), CACHED)
        val stickyResult = state.search("photo")
        assertEquals(setOf("remote:photo"), stickyResult.keys)
        val cachedResult = state.search(" note ")
        assertEquals(setOf("remote:note"), cachedResult.keys)
        assertEquals(CACHED, state.get("remote:note").getFlags())
    }

    @Test
    fun searchIsCaseInsensitiveAndStickyWinsOverCachedDuplicate() {
        val state = VirtualFileState()
        state.put("remote:mixed", item("MixedCase.TXT"), STICKY)
        state.put("remote:mixed", item("old.txt"), CACHED)
        state.put("remote:other", item("OTHER.txt"), CACHED)

        val result = state.search("mixedcase")
        assertEquals(setOf("remote:mixed"), result.keys)
        assertEquals(STICKY, result.getValue("remote:mixed").getFlags())
        assertEquals("MixedCase.TXT", result.getValue("remote:mixed").item?.name)
        assertEquals(setOf("remote:other"), state.search("other").keys)
    }

    @Test
    fun removeWithPrefixDropsMatchingStickyAndCachedEntries() {
        val state = VirtualFileState()
        state.put("remote:/dir", item("dir"), STICKY)
        state.put("remote:/dir/child", item("child"), CACHED)
        state.put("remote:/directory", item("directory"), CACHED)

        state.removeWithPrefix("remote:/dir/")

        assertNull(state.get("remote:/dir/child").item)
        assertNotNull(state.get("remote:/dir").item)
        assertNotNull(state.get("remote:/directory").item)
    }
}
