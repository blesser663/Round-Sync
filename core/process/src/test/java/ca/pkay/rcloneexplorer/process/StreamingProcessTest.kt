package ca.pkay.rcloneexplorer.process

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReference

@Suppress("LargeClass")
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
        assertTrue(spoolFile!!.exists())
        assertTrue(stream.spoolBackingOpenForTest())

        stream.destroy()
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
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
        assertTrue(spoolFile!!.exists())
        assertTrue(stream.spoolBackingOpenForTest())
        stream.destroy()
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
    }

    @Test(timeout = 15_000)
    fun rawErrorStreamReadsLargePayloadLosslesslyAfterProcessExit() {
        val stderr = patternBytes(512 * 1024 + 321)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()
        assertNotNull(spoolFile)
        assertTrue(spoolFile!!.exists())
        assertTrue(stream.spoolBackingOpenForTest())

        val received = stream.errorStream.use { it.readBytes() }

        assertArrayEquals(stderr, received)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun rawUtf8JsonLinesRemainIntactAfterProcessExit() {
        val lines =
            (0 until 3_000).map { index ->
                """{"level":"info","msg":"transfer $index café € 😀 ${"x".repeat(80)}","stats":{}}"""
            }
        val stderr = lines.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)
        assertTrue(stderr.size > 128 * 1024)
        val stdout = "done-€".toByteArray(Charsets.UTF_8)
        val process = ScriptedProcess(stdout, stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertEquals(0, stream.waitFor())

        val receivedBytes = stream.errorStream.use { it.readBytes() }
        assertArrayEquals(stderr, receivedBytes)
        assertEquals(lines, receivedBytes.toString(Charsets.UTF_8).split("\n").dropLast(1))
        assertArrayEquals(stdout, stream.inputStream.use { it.readBytes() })
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun rawErrorStreamReadsSmallUtf8PayloadAfterProcessExit() {
        val stderr = "héllo € 😀\nsecond line\n".toByteArray(Charsets.UTF_8)
        val stdout = patternBytes(64)
        val process = ScriptedProcess(stdout, stderr, exitCode = 3)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())

        assertEquals(3, stream.waitFor())
        assertFalse(process.stdout.closed.get())
        assertTrue(process.errorStream.closed.get())
        assertTrue(process.stdin.closed.get())

        val received = stream.errorStream.use { it.readBytes() }
        assertArrayEquals(stderr, received)
        assertArrayEquals(stdout, stream.inputStream.use { it.readBytes() })
        assertFalse(stream.spoolFileForTest()!!.exists())
        stream.destroy()
        assertTrue(process.stdout.closed.get())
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
    fun closingPostExitRawConsumerWithoutReadingCleansSpool() {
        val process = ScriptedProcess(ByteArray(0), patternBytes(4096), exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())

        stream.errorStream.close()

        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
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
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())
        assertArrayEquals(stderr, stream.errorStream.use { it.readBytes() })
        assertFalse(spoolFile.exists())
        assertArrayEquals(stdout, stream.inputStream.use { it.readBytes() })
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
    fun realPipeWithoutRawConsumerRetainsPostExitOutputAndCleansUp() {
        val bytes = 1024 * 1024
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "printf ok; head -c $bytes /dev/zero >&2; exit 0"),
                emptyArray(),
            )

        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())
        assertArrayEquals(ByteArray(bytes), stream.errorStream.use { it.readBytes() })
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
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

    @Test(timeout = 10_000)
    fun destroyEscalationUsesInjectedForceKillerForStubbornChild() {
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
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = { target ->
                    killerCalls.incrementAndGet()
                    process.completeForcedTerminationForTest()
                    target === process
                },
            ).stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))

        stream.destroy()

        assertEquals(1, killerCalls.get())
        assertEquals(0, process.forceDestroys.get())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(stream.spoolFileForTest()!!.exists())
    }

    @Test(timeout = 10_000)
    fun destroyEscalatesWhenProcessIgnoresDestroyEvenIfReaderExits() {
        val process =
            ScriptedProcess(
                stdoutBytes = ByteArray(0),
                stderrBytes = ByteArray(0),
                exitCode = 0,
                waitForBlocksUntilDestroyed = true,
                ignoreDestroy = true,
            )
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = {
                    killerCalls.incrementAndGet()
                    process.completeForcedTerminationForTest()
                    true
                },
            ).stream(arrayOf("fake"), emptyArray())
        assertTrue(stream.awaitDiagnosticReader(2_000))

        stream.destroy()

        assertEquals(1, killerCalls.get())
        assertEquals(0, process.forceDestroys.get())
        assertEquals(0, process.exitValue())
    }

    @Test(timeout = 10_000)
    fun destroyForciblyDoesNotForceAlreadyExitedProcess() {
        val process = ScriptedProcess(ByteArray(0), ByteArray(0), exitCode = 0)
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = {
                    killerCalls.incrementAndGet()
                    true
                },
            ).stream(arrayOf("fake"), emptyArray())
        stream.waitFor()
        process.exitNow()

        stream.destroyForcibly()

        assertEquals(0, killerCalls.get())
        assertEquals(0, process.forceDestroys.get())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
    }

    @Test(timeout = 10_000)
    fun destroyDoesNotForceAlreadyExitedProcess() {
        val process = ScriptedProcess(ByteArray(0), ByteArray(0), exitCode = 0)
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = {
                    killerCalls.incrementAndGet()
                    true
                },
            ).stream(arrayOf("fake"), emptyArray())
        stream.waitFor()
        process.exitNow()

        stream.destroy()

        assertEquals(0, killerCalls.get())
        assertEquals(0, process.forceDestroys.get())
    }

    @Test(timeout = 10_000)
    fun readerStuckAfterChildExitClosesReaderWithoutForceKillingExitedPid() {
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
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = {
                    killerCalls.incrementAndGet()
                    process.completeForcedTerminationForTest()
                    true
                },
            ).stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
        assertTrue(stream.diagnosticReaderAlive())
        process.exitNow()

        try {
            val started = System.nanoTime()
            stream.destroy()
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("destroy took ${elapsedMillis}ms", elapsedMillis < 4_000L)
            assertEquals(0, killerCalls.get())
            assertEquals(0, process.forceDestroys.get())
            assertTrue(process.errorStream.closed.get())
            assertTrue(process.stdout.closed.get())
            assertTrue(process.stdin.closed.get())
        } finally {
            process.completeForcedTerminationForTest()
        }
        assertTrue(stream.awaitDiagnosticReader(1_000))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        while (stream.diagnosticReaderAlive() && System.nanoTime() < deadline) {
            Thread.sleep(10)
        }
        assertFalse(stream.diagnosticReaderAlive())
    }

    @Test(timeout = 10_000)
    fun releaseUnclaimedStderrDeletesPostExitRetainedSpool() {
        val stderr = patternBytes(32 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())

        stream.releaseUnclaimedStderr()

        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals(-1, stream.errorStream.read())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun releaseUnclaimedStderrKeepsAttachedUnreadRawStream() {
        val stderr = patternBytes(32 * 1024)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val raw = stream.errorStream

        stream.releaseUnclaimedStderr()

        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())
        assertArrayEquals(stderr, raw.use { it.readBytes() })
        assertFalse(spoolFile.exists())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun awaitDiagnosticReaderReportsTimeoutUntilBlockedReaderExits() {
        val stderrReadStarted = CountDownLatch(1)
        val process =
            ScriptedProcess(
                stdoutBytes = ByteArray(0),
                stderrBytes = ByteArray(0),
                exitCode = 0,
                blockingStderr = true,
                stubbornStderr = true,
                stderrReadStarted = stderrReadStarted,
            )
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))

        assertFalse(stream.awaitDiagnosticReader(50))
        assertTrue(stream.diagnosticReaderAlive())

        process.completeForcedTerminationForTest()
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun repeatedAndConcurrentDestroyAreIdempotentAndBounded() {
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
        val killerCalls = AtomicInteger()
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = {
                    killerCalls.incrementAndGet()
                    false
                },
            ).stream(arrayOf("fake"), emptyArray())
        assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
        try {
            val started = CountDownLatch(1)
            val finished = CountDownLatch(2)
            val destroyStart = System.nanoTime()
            repeat(2) {
                Thread {
                    started.await()
                    stream.destroy()
                    finished.countDown()
                }.apply {
                    isDaemon = true
                    start()
                }
            }
            started.countDown()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - destroyStart)
            assertTrue("concurrent destroy took ${elapsedMillis}ms", elapsedMillis < 4_000L)
            assertEquals(1, process.destroyed.get())
            assertEquals(1, killerCalls.get())
            assertTrue(stream.diagnosticReaderAlive())

            val repeatedStart = System.nanoTime()
            stream.destroy()
            val repeatedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - repeatedStart)
            assertTrue("repeated destroy took ${repeatedMillis}ms", repeatedMillis < 300L)
            assertEquals(1, process.destroyed.get())
            assertEquals(1, killerCalls.get())
        } finally {
            process.completeForcedTerminationForTest()
        }
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
    }

    @Test(timeout = 20_000)
    fun destroyDuringBackpressureStopsDrainAndCleansSpool() {
        val stream =
            ProcessExecutor().stream(
                arrayOf("sh", "-c", "head -c 20971520 /dev/zero >&2; sleep 30"),
                emptyArray(),
            )
        val raw = stream.errorStream
        val backpressureThreshold = 16 * 1024 * 1024 - 8192
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (stream.spoolBufferedBytesForTest() < backpressureThreshold &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(10)
        }
        assertTrue(
            "spool did not reach backpressure, buffered=${stream.spoolBufferedBytesForTest()}",
            stream.spoolBufferedBytesForTest() >= backpressureThreshold,
        )
        assertTrue(stream.diagnosticReaderAlive())
        val spoolFile = stream.spoolFileForTest()!!

        val started = System.nanoTime()
        stream.destroy()
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertTrue("destroy during backpressure took ${elapsedMillis}ms", elapsedMillis < 5_000L)
        assertTrue(stream.awaitDiagnosticReader(1_000))
        assertFalse(stream.diagnosticReaderAlive())
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertTrue(stream.waitFor(3_000, TimeUnit.MILLISECONDS))
        runCatching { raw.close() }
    }

    @Test(timeout = 10_000)
    fun sharedRawStreamHasSingleCursorAndSafeConcurrentSingleByteReads() {
        val payload = ByteArray(256 * 64) { (it % 256).toByte() }
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val first = stream.errorStream
        val second = stream.errorStream
        assertSame(first, second)
        val counts = AtomicIntegerArray(256)
        val readers =
            (0 until 2).map {
                Thread {
                    try {
                        while (true) {
                            val value = first.read()
                            if (value < 0) break
                            counts.incrementAndGet(value)
                        }
                    } catch (_: IOException) {
                        // Stream closed during test teardown.
                    }
                }.apply {
                    isDaemon = true
                    start()
                }
            }
        readers.forEach { it.join(5_000) }
        readers.forEach { assertFalse(it.isAlive) }
        repeat(256) { value ->
            assertEquals(64, counts.get(value))
        }
        first.close()
        assertFalse(stream.spoolFileForTest()!!.exists())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun spoolCreationFailureFallsBackToMemoryWithoutConsumerIOException() {
        val payload = patternBytes(200_000)
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = { false },
                spoolFileFactory = { null },
            ).stream(arrayOf("fake"), emptyArray())
        assertNull(stream.spoolFileForTest())
        assertTrue(stream.spoolBackingOpenForTest())

        assertEquals(0, stream.waitFor())

        val received = stream.errorStream.use { it.readBytes() }
        assertArrayEquals(payload, received)
        assertTrue(stream.diagnosticText().endsWith(String(payload, payload.size - 1024, 1024)))
        assertFalse(stream.spoolBackingOpenForTest())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun spoolOpenFailureFallsBackToMemory() {
        val directory =
            File(System.getProperty("java.io.tmpdir"), "stderr-open-failure-${System.nanoTime()}").apply {
                assertTrue(mkdirs())
            }
        val payload = patternBytes(64 * 1024)
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        try {
            val stream =
                ProcessExecutor(
                    spawn = { _, _ -> process },
                    forceDestroyer = { false },
                    spoolFileFactory = { directory },
                ).stream(arrayOf("fake"), emptyArray())
            assertTrue(stream.spoolBackingOpenForTest())

            assertEquals(0, stream.waitFor())

            assertArrayEquals(payload, stream.errorStream.use { it.readBytes() })
            assertFalse(stream.spoolBackingOpenForTest())
            assertTrue(directory.isDirectory)
            stream.destroy()
        } finally {
            assertTrue(directory.delete())
        }
    }

    @Test(timeout = 10_000)
    fun midstreamBackingFailurePreservesUnreadBytesInMemoryFallback() {
        val payload = patternBytes(128 * 1024)
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())

        stream.failSpoolBackingForTest()

        assertFalse(spoolFile.exists())
        assertArrayEquals(payload, stream.errorStream.use { it.readBytes() })
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun memoryFallbackBeyondCapDrainsWithoutBlockingAndReturnsEof() {
        val payload = patternBytes(2 * 1024 * 1024)
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = { false },
                spoolFileFactory = { null },
            ).stream(arrayOf("fake"), emptyArray())

        assertEquals(0, stream.waitFor())

        val firstByte = stream.errorStream.use { it.read() }
        assertEquals(-1, firstByte)
        assertTrue(stream.diagnosticText().isNotEmpty())
        assertTrue(stream.diagnosticText().length <= StreamingProcess.MAX_DIAGNOSTIC_BYTES)
        assertFalse(stream.spoolBackingOpenForTest())
        stream.destroy()
    }

    @Test(timeout = 10_000)
    fun attachedUnreadPostExitRawStreamIsKeptUntilDestroyed() {
        val stderr = patternBytes(4096)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())

        val raw = stream.errorStream
        stream.expireUnclaimedRetentionForTest()
        assertTrue(spoolFile.exists())
        assertTrue(stream.spoolBackingOpenForTest())

        stream.destroy()
        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals(-1, raw.read())
    }

    @Test(timeout = 10_000)
    fun unclaimedPostExitSpoolExpiresBoundedly() {
        val stderr = patternBytes(4096)
        val process = ScriptedProcess(ByteArray(0), stderr, exitCode = 0)
        val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
        assertEquals(0, stream.waitFor())
        val spoolFile = stream.spoolFileForTest()!!
        assertTrue(spoolFile.exists())
        assertTrue(stream.spoolBackingOpenForTest())

        stream.expireUnclaimedRetentionForTest()

        assertFalse(spoolFile.exists())
        assertFalse(stream.spoolBackingOpenForTest())
        assertEquals(-1, stream.errorStream.read())
        stream.destroy()
    }

    @Test(timeout = 15_000)
    fun rawAttachmentRacingProducerExitReceivesExactBytes() {
        val payload = patternBytes(64 * 1024)
        repeat(10) { iteration ->
            val process = ScriptedProcess(ByteArray(0), payload, exitCode = iteration)
            val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
            val start = CountDownLatch(1)
            val exitResult = AtomicReference<Int>()
            val rawResult = AtomicReference<Result<ByteArray>>()
            val exitThread =
                Thread {
                    start.await()
                    exitResult.set(stream.waitFor())
                }.apply {
                    isDaemon = true
                    start()
                }
            val rawThread =
                Thread {
                    start.await()
                    rawResult.set(runCatching { stream.errorStream.use { it.readBytes() } })
                }.apply {
                    isDaemon = true
                    start()
                }
            start.countDown()
            exitThread.join(5_000)
            rawThread.join(5_000)

            assertFalse(exitThread.isAlive)
            assertFalse(rawThread.isAlive)
            assertEquals(iteration, exitResult.get())
            assertArrayEquals(payload, rawResult.get()!!.getOrThrow())
            stream.destroy()
        }
    }

    @Test(timeout = 10_000)
    fun staleSpoolFilesAreCleanedWhenSpoolInitializes() {
        val directory =
            File(System.getProperty("java.io.tmpdir"), "stderr-stale-cleanup-${System.nanoTime()}").apply {
                assertTrue(mkdirs())
            }
        val stale =
            File(directory, "rclone-stderr-stale.log").apply {
                assertTrue(createNewFile())
                assertTrue(setLastModified(System.currentTimeMillis() - 7L * 60 * 60 * 1000))
            }
        val recent =
            File(directory, "rclone-stderr-recent.log").apply {
                assertTrue(createNewFile())
            }
        try {
            val stream =
                ProcessExecutor(directory).stream(
                    arrayOf("sh", "-c", "exit 0"),
                    emptyArray(),
                )
            assertEquals(0, stream.waitFor())
            stream.destroy()

            assertFalse(stale.exists())
            assertTrue(recent.exists())
        } finally {
            recent.delete()
            directory.delete()
        }
    }

    @Test(timeout = 10_000)
    fun writeFailureFallsBackToMemoryWithoutConsumerIOException() {
        val fullDevice = File("/dev/full")
        assumeTrue("requires /dev/full", fullDevice.exists())
        val payload = patternBytes(200_000)
        val process = ScriptedProcess(ByteArray(0), payload, exitCode = 0)
        val stream =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = { false },
                spoolFileFactory = { fullDevice },
            ).stream(arrayOf("fake"), emptyArray())
        assertTrue(stream.spoolBackingOpenForTest())

        assertEquals(0, stream.waitFor())

        val received = stream.errorStream.use { it.readBytes() }
        assertArrayEquals(payload, received)
        assertTrue(stream.diagnosticText().endsWith(String(payload, payload.size - 1024, 1024)))
        assertFalse(stream.spoolBackingOpenForTest())
        assertTrue(stream.awaitDiagnosticReader(1_000))
        stream.destroy()
        assertTrue(fullDevice.exists())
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
            val spoolFile = stream.spoolFileForTest()!!
            assertTrue(spoolFile.exists())
            stream.destroy()
            assertFalse(spoolFile.exists())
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
        private val ignoreDestroy: Boolean = false,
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
            if (!stubbornStderr && !ignoreDestroy) {
                exited = true
                destroyLatch.countDown()
            }
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            completeForcedTerminationForTest()
            return this
        }

        fun completeForcedTerminationForTest() {
            exited = true
            destroyLatch.countDown()
            errorStream.unblockForForce()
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
