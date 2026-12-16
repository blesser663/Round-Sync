package ca.pkay.rcloneexplorer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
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

    private class FakeProcess : Process() {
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
            if (exitCode == null) exit(0)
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
