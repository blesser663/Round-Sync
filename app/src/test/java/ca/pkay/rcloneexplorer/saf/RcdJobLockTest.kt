package ca.pkay.rcloneexplorer.saf

import ca.pkay.rcloneexplorer.RcloneRcd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RcdJobLockTest {
    private fun status(success: Boolean) =
        RcloneRcd.JobStatusResponse().apply {
            this.success = success
            finished = true
            endTime = 123L
        }

    @Test
    fun completionBeforeAwaitIsNotLost() {
        val lock = RcdJobLock(5_000)
        var callbackStatus: RcloneRcd.JobStatusResponse? = null
        val listener = lock.listener { callbackStatus = it }
        listener.handleJobStatus(status(true))
        assertTrue(lock.await())
        assertEquals(true, callbackStatus?.success)
        assertEquals(123L, callbackStatus?.endTime)
    }

    @Test
    fun completionFromAnotherThreadWakesWaiter() {
        val lock = RcdJobLock(5_000)
        val listener = lock.listener {}
        val executor = Executors.newSingleThreadExecutor()
        try {
            executor.submit {
                Thread.sleep(50)
                listener.handleJobStatus(status(false))
            }
            val started = System.nanoTime()
            assertTrue(lock.await())
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun waiterObservesCallbackSideEffects() {
        val lock = RcdJobLock(5_000)
        var callbackDone = false
        val listener =
            lock.listener {
                Thread.sleep(50)
                callbackDone = true
            }
        val executor = Executors.newSingleThreadExecutor()
        try {
            executor.submit { listener.handleJobStatus(status(true)) }
            assertTrue(lock.await())
            assertTrue(callbackDone)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun callbackFailureStillReleasesWaiter() {
        val lock = RcdJobLock(5_000)
        val listener =
            lock.listener {
                throw IllegalStateException("boom")
            }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit { listener.handleJobStatus(status(true)) }
            assertTrue(lock.await())
            val failure = assertThrows(ExecutionException::class.java) { future.get() }
            assertTrue(failure.cause is IllegalStateException)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun timeoutReturnsFalseWithoutCompletion() {
        val lock = RcdJobLock(50)
        val started = System.nanoTime()
        assertFalse(lock.await())
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue(elapsedMillis >= 30)
        assertTrue(elapsedMillis < 2_000)
    }
}
