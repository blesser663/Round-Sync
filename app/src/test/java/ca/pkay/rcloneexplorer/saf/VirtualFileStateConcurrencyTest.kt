package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd.ListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)

class VirtualFileStateConcurrencyTest {
    private fun item(name: String) =
        ListItem().apply {
            this.name = name
            path = "/$name"
        }

    @Test
    fun stickiesSnapshotIsNotMutatedByLaterWrites() {
        val state = VirtualFileState()
        state.put("remote:one", item("one"), STICKY)
        val snapshot = state.getStickies()
        state.put("remote:two", item("two"), STICKY)
        assertEquals(setOf("remote:one"), snapshot.keys)
        assertEquals(setOf("remote:one", "remote:two"), state.getStickies().keys)
    }

    @Test
    fun concurrentCacheWritesAndReadsDoNotFail() {
        val state = VirtualFileState()
        val failure = AtomicReference<Throwable?>()
        val writer =
            Thread {
                runCatching {
                    repeat(2_000) { index ->
                        state.put("remote:$index", item("$index"), CACHED)
                    }
                }.onFailure { failure.set(it) }
            }
        val reader =
            Thread {
                runCatching {
                    repeat(2_000) { index ->
                        state.get("remote:$index")
                        state.search("$index")
                        if (index % 5 == 0) state.clearCache()
                    }
                }.onFailure { failure.set(it) }
            }
        writer.start()
        reader.start()
        writer.join()
        reader.join()
        assertNull(failure.get())
        state.put("remote:sticky", item("sticky"), STICKY)
        state.clearCache()
        assertEquals("sticky", state.get("remote:sticky").item?.name)
    }
}
