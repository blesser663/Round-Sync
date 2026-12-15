package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RcdJobLockCompletionTest {
    @Test
    fun duplicateCompletionInvokesCallbackOnce() {
        val lock = RcdJobLock(1_000)
        var callbacks = 0
        val listener =
            lock.listener {
                callbacks++
            }
        val status =
            RcloneRcd.JobStatusResponse().apply {
                finished = true
                success = true
                endTime = 42L
            }
        listener.handleJobStatus(status)
        listener.handleJobStatus(status)
        assertTrue(lock.await())
        assertEquals(1, callbacks)
    }
}
