package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
        assertFalse(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())
        val spoolFile = stream.spoolFileForTest()
        assertNotNull(spoolFile)
        assertFalse(spoolFile!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())

        stream.destroy()
        assertTrue(process.stdout.closed.get())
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
        val spoolFile = stream.spoolFileForTest()
        assertNotNull(spoolFile)
        assertFalse(spoolFile!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun rawErrorStreamIsLosslessBeyondTheRemovedLiveBufferBound() {
        val stderr = patternBytes(512 * 1024 + 321)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val received = stream.errorStream.use { it.readBytes() }
        assertEquals(0, stream.waitFor())

        assertArrayEquals(stderr, received)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        val spoolFile = stream.spoolFileForTest()
        assertNotNull(spoolFile)
        assertFalse(spoolFile!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun rawJsonLinesRemainIntactBeyondTheOldLiveBufferBound() {
        val lines =
            (0 until 5_000).map { index ->
                """{"level":"info","msg":"transfer $index ${"x".repeat(80)}","stats":{}}"""
            }
        val stderr = lines.joinToString("\n", postfix = "\n").toByteArray()
        assertTrue(stderr.size > 128 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val receivedLines = stream.errorStream.bufferedReader().useLines { it.toList() }
        assertEquals(0, stream.waitFor())

        assertEquals(lines, receivedLines)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun liveErrorStreamDeliversRawStderrToActiveConsumers() {
        val stderr = patternBytes(256 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val received = stream.errorStream.use { it.readBytes() }
        assertEquals(0, stream.waitFor())

        assertArrayEquals(stderr, received)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun closingRawConsumerEarlyDoesNotBlockProducerAndCleansSpool() {
        val stderr = patternBytes(512 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        val raw = stream.errorStream
        raw.close()

        assertFalse(stream.spoolBackingOpenForTest())
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertEquals(0, stream.waitFor())
        assertEquals(stderr.size, process.errorStream.consumed.get())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun waitForLeavesStdoutReadableAfterExit() {
        val stdout = patternBytes(200_000)
        val stderr = patternBytes(32 * 1024)
        val process = ScriptedProcess(stdout, stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertEquals(0, stream.waitFor())

        assertFalse(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())
        assertArrayEquals(stdout, stream.inputStream.use { it.readBytes() })
        assertFalse(stream.spoolFileForTest()!!.exists())

        stream.destroy()
        assertTrue(process.stdout.closed.get())
    }

    @Test(timeout = 10_000)
    fun configuredSpoolDirectoryIsUsedAndCleanedOnExit() {
        val directory =
            File(System.getProperty("java.io.tmpdir"), "stderr-spool-test-${System.nanoTime()}").apply {
                assertTrue(mkdirs())
            }
        try {
            val stream =
                ProcessExecutor(directory).stream(
                    arrayOf("sh", "-c", "printf ok; exit 0"),
                    emptyArray(),
                )
            val spoolFile = stream.spoolFileForTest()
            assertNotNull(spoolFile)
            assertEquals(directory, spoolFile!!.parentFile)

            assertEquals(0, stream.waitFor())

            assertFalse(spoolFile.exists())
            assertFalse(stream.spoolBackingOpenForTest())
            assertEquals("ok", stream.inputStream.bufferedReader().use { it.readText() })
            stream.destroy()
        } finally {
            assertTrue(directory.delete())
        }
    }

    @Test(timeout = 10_000)
    fun realProcessStdoutRemainsReadableAfterWaitFor() {
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "printf first; printf second"),
                emptyArray(),
            )

        assertEquals(0, stream.waitFor())

        val output = stream.inputStream.bufferedReader().use { it.readText() }
        assertEquals("firstsecond", output)
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun waitForWithTimeoutPollsExitValueAndWaitsForExit() {
        val process =
            ScriptedProcess(
                stdoutBytes = patternBytes(64),
                stderrBytes = ByteArray(0),
                exitCode = 4,
                waitForBlocksUntilDestroyed = true,
                forbidTimedWait = true,
            )
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertFalse(stream.waitFor(50, TimeUnit.MILLISECONDS))
        assertFalse(process.stdout.closed.get())
        assertFalse(process.stdin.closed.get())

        process.exitNow()

        assertTrue(stream.waitFor(2_000, TimeUnit.MILLISECONDS))
        assertTrue(process.stdin.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertFalse(process.stdout.closed.get())
        assertArrayEquals(patternBytes(64), stream.inputStream.use { it.readBytes() })
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun realBackpressuredPipePreservesLargeStderrLosslessly() {
        val bytes = 512 * 1024
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "head -c $bytes /dev/zero >&2; exit 7"),
                emptyArray(),
            )

        val received = stream.errorStream.use { it.readBytes() }
        assertEquals(7, stream.waitFor())

        assertArrayEquals(ByteArray(bytes), received)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun realPipeWithoutRawConsumerDrainsAndCleansUp() {
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "printf ok; head -c 1048576 /dev/zero >&2; exit 0"),
                emptyArray(),
            )

        assertEquals(0, stream.waitFor())

        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals("ok", stream.inputStream.bufferedReader().use { it.readText() })
        stream.destroy()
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
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals("", stream.awaitDiagnosticText())
    }

    @Test(timeout = 10_000)
    fun destroyCompletesBlockedRawConsumerWithEofAndCleanup() {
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
        val readResult = AtomicReference<Result<ByteArray>>()
        val consumer =
            Thread {
                readResult.set(runCatching { stream.errorStream.use { it.readBytes() } })
            }.apply {
                isDaemon = true
                start()
            }

        stream.destroy()
        consumer.join(2_000)

        assertFalse(consumer.isAlive)
        assertTrue(readResult.get()!!.isSuccess)
        assertArrayEquals(ByteArray(0), readResult.get()!!.getOrThrow())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
    }

    @Test(timeout = 20_000)
    fun realPipeWithoutRawConsumerBeyondUnclaimedCapDrainsAndCleansUp() {
        val bytes = 17 * 1024 * 1024
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "printf ok; head -c $bytes /dev/zero >&2; exit 0"),
                emptyArray(),
            )

        assertEquals(0, stream.waitFor())

        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals("ok", stream.inputStream.bufferedReader().use { it.readText() })
        stream.destroy()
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
        assertFalse(stream.spoolFileForTest()!!.exists())
        assertFalse(stream.spoolBackingOpenForTest())
    }

    @Test(timeout = 10_000)
    fun destroyEscalatesWhenStubbornChildKeepsReaderBlocked() {
        val stderrReadStarted = CountDownLatch(1)
        val process =
            ScriptedProcess(
                stdoutBytes = ByteArray(0),
                stderrBytes = ByteArray(0),
                exitCode = 0,
                blockingStderr = true,
                stubbornStderr = true,
                stderrReadStarted = stderrReadStarted,
                waitForBlocksUntilDestroyed = true,
            )
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
        assertTrue(stream.diagnosticReaderAlive())

        stream.destroy()

        assertEquals(1, process.forceDestroys.get())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertTrue(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())
        assertFalse(stream.spoolFileForTest()!!.exists())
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
            assertFalse(process.stdout.closed.get())
            assertTrue(process.errorStream.closed.get())
            assertTrue(process.stdin.closed.get())
            assertFalse(stream.spoolFileForTest()!!.exists())
            stream.destroy()
            assertTrue(process.stdout.closed.get())
        }
    }

    @Suppress("LongParameterList")
    private class ScriptedProcess(
        stdoutBytes: ByteArray,
        stderrBytes: ByteArray,
        private val exitCode: Int,
        blockingStderr: Boolean = false,
        private val stubbornStderr: Boolean = false,
        stderrReadStarted: CountDownLatch? = null,
        private val waitForBlocksUntilDestroyed: Boolean = false,
        private val forbidTimedWait: Boolean = false,
    ) : Process() {
        val stdout = ScriptedInputStream(stdoutBytes)
        val errorStream =
            ScriptedInputStream(
                stderrBytes,
                blockUntilClosed = blockingStderr,
                readStarted = stderrReadStarted,
                stubborn = stubbornStderr,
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

        @Suppress("NewApi")
        override fun waitFor(
            timeout: Long,
            unit: TimeUnit,
        ): Boolean {
            if (forbidTimedWait) {
                throw AssertionError("timed waitFor must not be delegated to the API 26 method")
            }
            return super.waitFor(timeout, unit)
        }

        override fun exitValue(): Int {
            if (!exited) throw IllegalThreadStateException()
            return exitCode
        }

        fun exitNow() {
            exited = true
            destroyLatch.countDown()
        }

        override fun destroy() {
            destroyed.incrementAndGet()
            if (!stubbornStderr) {
                exited = true
                destroyLatch.countDown()
            }
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            exited = true
            destroyLatch.countDown()
            errorStream.unblockForForce()
            return this
        }
    }

    private class ScriptedInputStream(
        private val bytes: ByteArray,
        private val blockUntilClosed: Boolean = false,
        private val readStarted: CountDownLatch? = null,
        private val stubborn: Boolean = false,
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
            var interrupted = false
            var waiting = true
            while (waiting) {
                try {
                    closeLatch.await()
                    waiting = false
                } catch (_: InterruptedException) {
                    // Simulate a child whose pipe stays blocked until it is killed.
                    interrupted = true
                    waiting = stubborn
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt()
            }
            throw IOException("Stream closed")
        }

        fun unblockForForce() {
            closeLatch.countDown()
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
            if (!stubborn) {
                closeLatch.countDown()
            }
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
