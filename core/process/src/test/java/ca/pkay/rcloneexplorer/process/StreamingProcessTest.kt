package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class StreamingProcessTest {
    @Test(timeout = 10_000)
    fun streamDrainsStderrConcurrentlyAndPreservesExactStdout() {
        val stderr = patternBytes(2 * 1024 * 1024)
        val stdout = ByteArray(200_000) { ((it * 31) % 251).toByte() }
        val process = ScriptedProcess(stdout, stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val received = stream.inputStream.readBytes()
        assertEquals(0, stream.waitFor())

        assertArrayEquals(stdout, received)
        assertEquals(stderr.size, process.errorStream.consumed.get())
        assertTrue(process.waitObservedFullyDrained)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertEquals(
            String(stderr, stderr.size - StreamingProcess.MAX_DIAGNOSTIC_BYTES, StreamingProcess.MAX_DIAGNOSTIC_BYTES),
            stream.diagnosticText(),
        )
        assertTrue(stream.diagnosticText().length <= StreamingProcess.MAX_DIAGNOSTIC_BYTES)
        assertTrue(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())
    }

    @Test(timeout = 10_000)
    fun diagnosticTailIsBoundedEvenWithoutReadingTheLiveErrorStream() {
        val stderr = ("fatal-tail\n".repeat(40_000)).toByteArray()
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 17)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertEquals(17, stream.waitFor())

        val diagnostic = stream.diagnosticText()
        assertTrue(diagnostic.length <= StreamingProcess.MAX_DIAGNOSTIC_BYTES)
        assertTrue(diagnostic.endsWith("fatal-tail\n"))
        assertEquals(stderr.size, process.errorStream.consumed.get())
        assertFalse(stream.diagnosticReaderAlive())
    }

    @Test(timeout = 10_000)
    fun liveErrorStreamDeliversRawStderrToActiveConsumers() {
        val stderr = patternBytes(64 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val received = stream.errorStream.readBytes()
        assertEquals(0, stream.waitFor())

        assertArrayEquals(stderr, received)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
    }

    @Test(timeout = 10_000)
    fun destroyingStreamStopsReaderAndClosesAllStreams() {
        val stderrReadStarted = CountDownLatch(1)
        val process =
            ScriptedProcess(
                stdoutBytes = ByteArray(0),
                stderrBytes = ByteArray(0),
                exitCode = 0,
                blockingStderr = true,
                stderrReadStarted = stderrReadStarted,
                waitForBlocksUntilDestroyed = true,
            )
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
        assertTrue(stream.diagnosticReaderAlive())

        stream.destroy()

        assertTrue(process.destroyed.get() >= 1)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertTrue(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())
        assertEquals("", stream.awaitDiagnosticText())
    }

    @Test(timeout = 10_000)
    fun destroyForciblyUsesDelegateForcedTermination() {
        val stderrReadStarted = CountDownLatch(1)
        val process =
            ScriptedProcess(
                stdoutBytes = ByteArray(0),
                stderrBytes = ByteArray(0),
                exitCode = 0,
                blockingStderr = true,
                stderrReadStarted = stderrReadStarted,
                waitForBlocksUntilDestroyed = true,
            )
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))

        stream.destroyForcibly()

        assertEquals(1, process.forceDestroys.get())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertTrue(process.errorStream.closed.get())
    }

    @Test(timeout = 20_000)
    fun repeatedStreamsReleaseReadersAndStreamsOnExit() {
        repeat(25) { index ->
            val process = ScriptedProcess(ByteArray(16), patternBytes(32 * 1024), exitCode = index % 2)
            val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
            stream.inputStream.readBytes()
            assertEquals(index % 2, stream.waitFor())
            assertTrue(stream.awaitDiagnosticReader(1_000))
            assertFalse(stream.diagnosticReaderAlive())
            assertTrue(process.stdout.closed.get())
            assertTrue(process.errorStream.closed.get())
            assertTrue(process.stdin.closed.get())
        }
    }

    private class ScriptedProcess(
        stdoutBytes: ByteArray,
        stderrBytes: ByteArray,
        private val exitCode: Int,
        blockingStderr: Boolean = false,
        stderrReadStarted: CountDownLatch? = null,
        private val waitForBlocksUntilDestroyed: Boolean = false,
    ) : Process() {
        val stdout = ScriptedInputStream(stdoutBytes)
        val errorStream =
            ScriptedInputStream(
                stderrBytes,
                blockUntilClosed = blockingStderr,
                readStarted = stderrReadStarted,
            )
        val stdin = TrackingOutputStream()
        val destroyed = AtomicInteger()
        val forceDestroys = AtomicInteger()

        @Volatile
        var waitObservedFullyDrained = false
        private val destroyLatch = CountDownLatch(1)

        @Volatile
        private var exited = false

        override fun getOutputStream(): OutputStream = stdin

        override fun getInputStream(): InputStream = stdout

        override fun getErrorStream(): InputStream = errorStream

        override fun waitFor(): Int {
            if (waitForBlocksUntilDestroyed) {
                destroyLatch.await()
            } else {
                waitObservedFullyDrained = errorStream.eof.await(5, TimeUnit.SECONDS)
                check(waitObservedFullyDrained) { "stderr was not drained before waitFor" }
            }
            exited = true
            return exitCode
        }

        override fun exitValue(): Int {
            if (!exited) throw IllegalThreadStateException()
            return exitCode
        }

        override fun destroy() {
            destroyed.incrementAndGet()
            exited = true
            destroyLatch.countDown()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            exited = true
            destroyLatch.countDown()
            return this
        }
    }

    private class ScriptedInputStream(
        private val bytes: ByteArray,
        private val blockUntilClosed: Boolean = false,
        private val readStarted: CountDownLatch? = null,
    ) : InputStream() {
        val consumed = AtomicInteger()
        val closed = AtomicBoolean(false)
        val eof = CountDownLatch(1)
        private val closeLatch = CountDownLatch(1)
        private val position = AtomicInteger()

        override fun read(): Int {
            val single = ByteArray(1)
            val count = read(single, 0, 1)
            return if (count < 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(
            destination: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (offset < 0 || length < 0 || offset > destination.size - length) {
                throw IndexOutOfBoundsException("Invalid offset or length")
            }
            return when {
                length == 0 -> 0
                closed.get() -> throw IOException("Stream closed")
                blockUntilClosed -> waitUntilClosed()
                else -> readAvailable(destination, offset, length)
            }
        }

        private fun waitUntilClosed(): Int {
            readStarted?.countDown()
            try {
                closeLatch.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Stream closed")
            }
            throw IOException("Stream closed")
        }

        private fun readAvailable(
            destination: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            val start = position.get()
            if (start >= bytes.size) {
                eof.countDown()
                return -1
            }
            val count = minOf(length, bytes.size - start)
            System.arraycopy(bytes, start, destination, offset, count)
            position.set(start + count)
            consumed.addAndGet(count)
            return count
        }

        override fun close() {
            closed.set(true)
            closeLatch.countDown()
        }
    }

    private class TrackingOutputStream : OutputStream() {
        val closed = AtomicBoolean(false)
        private val written = ByteArrayOutputStream()

        override fun write(b: Int) {
            written.write(b)
        }

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            written.write(b, off, len)
        }

        override fun close() {
            closed.set(true)
        }
    }

    private companion object {
        fun patternBytes(size: Int): ByteArray = ByteArray(size) { ('a' + (it % 26)).code.toByte() }
    }
}
