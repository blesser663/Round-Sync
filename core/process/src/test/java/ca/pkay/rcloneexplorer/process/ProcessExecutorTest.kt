package ca.pkay.rcloneexplorer.process

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ProcessExecutorTest {
    @Test(timeout = 10000) fun drainsStderrBeforeStdoutAndScopesExitSix() {
        val result = ProcessExecutor().capture(arrayOf("sh", "-c",
            "head -c 262144 /dev/zero >&2; echo '[]'; exit 6"))
        assertEquals("[]", result.text.trim())
        assertTrue(result.diagnostic.length <= 1024)
        assertFalse(result.accepted())
        assertTrue(result.accepted(localListing = true))
    }

    @Test(timeout = 10000) fun cancelDestroysChildEvenDuringStart() {
        val started = CountDownLatch(1)
        val request = ProcessRequest()
        val pool = Executors.newSingleThreadExecutor()
        val child = ProcessBuilder("sleep", "30").start()
        val executor = ProcessExecutor { _, _ -> started.countDown(); child }
        try {
            val run = pool.submit<Boolean> {
                runCatching { executor.capture(arrayOf("sleep"), request = request) }.isFailure
            }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            request.cancel()
            assertTrue(run.get(4, TimeUnit.SECONDS))
            assertTrue(child.waitFor(1, TimeUnit.SECONDS))
        } finally {
            child.destroy()
            pool.shutdownNow()
        }
    }
}
