package ca.pkay.rcloneexplorer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rcd.RcdProcessCleanup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcloneRcdLifecycleTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeProcess(
        private var destroyFailures: Int = 0,
        private var forceDestroyFailures: Int = 0,
    ) : Process() {
        val destroys = AtomicInteger()
        private val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile private var exitCode: Int? = null

        fun exit(code: Int) {
            exitCode = code
            exited.countDown()
        }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return exitCode ?: 0
        }

        override fun exitValue(): Int = exitCode ?: throw IllegalThreadStateException()

        override fun destroy() {
            destroys.incrementAndGet()
            if (destroyFailures > 0) {
                destroyFailures--
                throw IOException("destroy failed")
            }
            if (exitCode == null) exit(0)
        }

        override fun destroyForcibly(): Process {
            if (forceDestroyFailures > 0) {
                forceDestroyFailures--
                throw IOException("force destroy failed")
            }
            if (exitCode == null) exit(0)
            return this
        }
    }

    @Test
    fun startSpawnsOnceUsesProvidedPortAndStopDestroysProcess() {
        val spawns = AtomicInteger()
        val args = AtomicReference<Array<String>>()
        val process = FakeProcess()
        val executor =
            ProcessExecutor { command, _ ->
                spawns.incrementAndGet()
                args.set(command)
                process
            }
        val rcd = RcloneRcd(context, null, executor) { 45678 }
        try {
            rcd.startRcd()
            rcd.startRcd()

            assertEquals(1, spawns.get())
            assertTrue(rcd.isAlive())
            assertTrue(args.get().toList().containsAll(listOf("--rc-addr", "localhost:45678", "rcd")))

            rcd.stopRcd()
            assertEquals(1, process.destroys.get())
            assertFalse(rcd.isAlive())

            rcd.stopRcd()
            assertEquals(1, process.destroys.get())
        } finally {
            rcd.stopRcd()
        }
    }

    @Test
    fun restartAfterStopOrCrashSpawnsReplacement() {
        val first = FakeProcess()
        val second = FakeProcess()
        val third = FakeProcess()
        val processes = ArrayDeque(listOf(first, second, third))
        val executor = ProcessExecutor { _, _ -> processes.removeFirst() }
        val rcd = RcloneRcd(context, null, executor) { 45678 }
        try {
            rcd.startRcd()
            assertTrue(rcd.isAlive())
            rcd.stopRcd()
            assertTrue(first.destroys.get() >= 1)

            rcd.startRcd()
            assertTrue(rcd.isAlive())
            second.exit(1)
            assertTrue(rcd.hasCrashed())
            assertFalse(rcd.isAlive())

            rcd.startRcd()
            assertFalse(rcd.hasCrashed())
            assertTrue(rcd.isAlive())
            assertTrue(first.destroys.get() >= 1)
            assertTrue(second.destroys.get() >= 1)
            assertEquals(0, third.destroys.get())
        } finally {
            rcd.stopRcd()
        }
        assertEquals(1, third.destroys.get())
    }

    @Test
    fun stopRcdRetriesDestroyAfterFirstFailure() {
        val process = FakeProcess(destroyFailures = 1, forceDestroyFailures = 1)
        val rcd = RcloneRcd(context, null, ProcessExecutor { _, _ -> process }) { 45678 }
        try {
            rcd.startRcd()
            rcd.stopRcd()

            assertEquals(2, process.destroys.get())
            assertFalse(rcd.isAlive())
        } finally {
            rcd.stopRcd()
        }
    }

    @Test
    fun failedDestroyIsRetainedAndRetriedOnNextStop() {
        val process = FakeProcess(destroyFailures = 3, forceDestroyFailures = 3)
        val rcd = RcloneRcd(context, null, ProcessExecutor { _, _ -> process }) { 45678 }
        try {
            rcd.startRcd()
            rcd.stopRcd()

            assertEquals(3, process.destroys.get())
            assertFalse(rcd.isAlive())

            rcd.stopRcd()

            assertEquals(4, process.destroys.get())
        } finally {
            rcd.stopRcd()
        }
    }

    @Test
    fun restartRetriesPendingDestroyFailureBeforeSpawningReplacement() {
        val first = FakeProcess(destroyFailures = 3, forceDestroyFailures = 3)
        val second = FakeProcess()
        val processes = ArrayDeque(listOf(first, second))
        val rcd = RcloneRcd(context, null, ProcessExecutor { _, _ -> processes.removeFirst() }) { 45678 }
        try {
            rcd.startRcd()
            rcd.stopRcd()
            assertEquals(3, first.destroys.get())

            rcd.startRcd()

            assertEquals(4, first.destroys.get())
            assertTrue(rcd.isAlive())
            assertEquals(0, second.destroys.get())
        } finally {
            rcd.stopRcd()
        }
        assertEquals(1, second.destroys.get())
    }

    @Test
    fun stopWaitsBoundedGraceForAsyncExitInsteadOfRetainingProcess() {
        val cleanup = RcdProcessCleanup(attemptGraceMillis = 200, pollIntervalMillis = 1)
        val process = PollExitProcess(exitAfterPolls = 3)
        val rcd =
            RcloneRcd(
                context,
                null,
                ProcessExecutor { _, _ -> process },
                cleanup,
            ) { 45678 }
        try {
            rcd.startRcd()
            rcd.stopRcd()

            assertEquals(1, process.destroys.get())
            assertTrue(cleanup.retryPending())
            assertEquals(1, process.destroys.get())
        } finally {
            rcd.stopRcd()
            cleanup.retryPending()
        }
    }

    @Test
    fun restartAbortsSpawnWhileRetainedProcessStillAlive() {
        val cleanup = RcdProcessCleanup(attemptGraceMillis = 5, pollIntervalMillis = 1)
        val stuck = DestroyIgnoringProcess()
        val replacement = FakeProcess()
        val spawns = AtomicInteger()
        val executor =
            ProcessExecutor { _, _ ->
                if (spawns.getAndIncrement() == 0) stuck else replacement
            }
        val rcd = RcloneRcd(context, null, executor, cleanup) { 45678 }
        try {
            rcd.startRcd()
            rcd.stopRcd()
            assertEquals(3, stuck.destroys.get())
            assertFalse(rcd.isAlive())

            val failure = runCatching { rcd.startRcd() }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertEquals(1, spawns.get())
            assertFalse(rcd.isAlive())
            assertEquals(6, stuck.destroys.get())

            stuck.release()
            rcd.startRcd()
            assertEquals(2, spawns.get())
            assertTrue(rcd.isAlive())
        } finally {
            stuck.release()
            rcd.stopRcd()
            cleanup.retryPending()
        }
    }

    @Test
    fun spawnFailureLeavesNoProcessAndAllowsRetry() {
        val calls = AtomicInteger()
        val process = FakeProcess()
        val executor =
            ProcessExecutor { _, _ ->
                if (calls.getAndIncrement() == 0) {
                    throw IOException("spawn failed")
                }
                process
            }
        val rcd = RcloneRcd(context, null, executor) { 45678 }
        try {
            val failure = runCatching { rcd.startRcd() }.exceptionOrNull()
            assertTrue(failure is RuntimeException)
            assertFalse(rcd.isAlive())

            rcd.startRcd()
            assertEquals(2, calls.get())
            assertTrue(rcd.isAlive())
        } finally {
            rcd.stopRcd()
        }
        assertEquals(1, process.destroys.get())
    }

    private class PollExitProcess(
        private val exitAfterPolls: Int,
    ) : Process() {
        val destroys = AtomicInteger()
        private val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()
        private var destroying = false
        private var polls = 0

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return 0
        }

        override fun exitValue(): Int {
            if (!destroying) throw IllegalThreadStateException()
            polls++
            if (polls < exitAfterPolls) throw IllegalThreadStateException()
            exited.countDown()
            return 0
        }

        override fun destroy() {
            destroys.incrementAndGet()
            destroying = true
        }

        override fun destroyForcibly(): Process = this
    }

    private class DestroyIgnoringProcess : Process() {
        val destroys = AtomicInteger()
        private val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile private var allowExit = false

        fun release() {
            allowExit = true
            exited.countDown()
        }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return 0
        }

        override fun exitValue(): Int {
            if (!allowExit) throw IllegalThreadStateException()
            return 0
        }

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process = this
    }

    @Test
    fun awaitListeningReturnsFalseWhenInterrupted() {
        val process = FakeProcess()
        val port =
            ServerSocket(0).use { socket ->
                socket.localPort
            }
        val rcd =
            RcloneRcd(
                context,
                null,
                ProcessExecutor { _, _ -> process },
            ) { port }
        try {
            rcd.startRcd()
            Thread.currentThread().interrupt()
            assertFalse(rcd.awaitListening())
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
            rcd.stopRcd()
        }
    }
}
