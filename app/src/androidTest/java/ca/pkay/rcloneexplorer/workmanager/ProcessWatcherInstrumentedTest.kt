package ca.pkay.rcloneexplorer.workmanager

import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ProcessWatcherInstrumentedTest {
    @Test(timeout = 30_000)
    fun sigtermIgnoringChildIsKilledAfterGrace() {
        val process = ProcessBuilder("sh", "-c", "trap '' TERM; while true; do :; done").start()
        var pid: Int? = null
        try {
            pid = extractProcessPid(process)
            assertNotNull("Could not determine child PID", pid)
            Thread.sleep(200)
            assertTrue("Child exited before test signal", isAlive(process))
            Os.kill(pid!!, OsConstants.SIGTERM)
            Thread.sleep(250)
            assertTrue("Child should ignore SIGTERM", isAlive(process))

            val started = System.nanoTime()
            runBlocking {
                process.destroyAndAwaitQuietly(graceMillis = 300, forceWaitMillis = 2000)
            }
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertFalse("Child should be dead after SIGKILL escalation", isAlive(process))
            assertTrue("Escalation happened before grace elapsed: ${elapsedMillis}ms", elapsedMillis >= 250)
            assertTrue("Cleanup took too long: ${elapsedMillis}ms", elapsedMillis < 4000)
        } finally {
            if (pid != null && pid > 0) {
                runCatching { Os.kill(pid, OsConstants.SIGKILL) }
            }
            runCatching { process.destroy() }
        }
    }

    private fun isAlive(process: Process): Boolean =
        try {
            process.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }
}
