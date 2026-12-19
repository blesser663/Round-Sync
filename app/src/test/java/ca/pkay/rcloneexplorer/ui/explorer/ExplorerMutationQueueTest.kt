package ca.pkay.rcloneexplorer.ui.explorer

import ca.pkay.rcloneexplorer.ui.ExplorerEffect
import ca.pkay.rcloneexplorer.ui.ExplorerMutation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerMutationQueueTest {
    private fun pending(
        id: Long,
        path: String = "//drive",
    ) = PendingExplorerMutation(
        effect = ExplorerEffect.ShowRenameDialog("item-$id"),
        mutation = ExplorerMutation.RENAME,
        pathWhenStarted = path,
        id = id,
    )

    @Test
    fun enqueueStartsFirstImmediatelyAndSerializesTheRest() {
        val queue = ExplorerMutationQueue()
        val started = mutableListOf<ExplorerEffect>()
        val first = pending(1)
        val second = pending(2, "//drive/sub")

        queue.enqueue(first) { started += it }
        assertEquals(listOf(first.effect), started)
        assertEquals(1L, queue.activeId)
        assertEquals("//drive", queue.activePathWhenStarted)
        assertTrue(queue.hasActive)

        queue.enqueue(second) { started += it }
        assertEquals(1, started.size)

        assertEquals(first, queue.finish(1))
        assertNull(queue.activeId)
        assertFalse(queue.hasActive)

        assertEquals(second, queue.takeNext())
        assertEquals(2L, queue.activeId)
        assertEquals("//drive/sub", queue.activePathWhenStarted)
        assertNull(queue.takeNext())
    }

    @Test
    fun finishIgnoresZeroStaleAndRepeatedIds() {
        val queue = ExplorerMutationQueue()
        val first = pending(5)
        queue.enqueue(first) {}

        assertNull(queue.finish(0))
        assertNull(queue.finish(4))
        assertNull(queue.finish(6))
        assertEquals(5L, queue.activeId)

        assertEquals(first, queue.finish(5))
        assertNull(queue.finish(5))
        assertNull(queue.activeId)
    }

    @Test
    fun takeNextReturnsNullWhenNoMutationIsQueued() {
        assertNull(ExplorerMutationQueue().takeNext())
    }
}
