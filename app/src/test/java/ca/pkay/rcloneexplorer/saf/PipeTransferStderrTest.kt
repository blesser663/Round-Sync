package ca.pkay.rcloneexplorer.saf

import android.content.Context
import android.os.CancellationSignal
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.DiagnosticProcess
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneFileSystem
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import ca.pkay.rcloneexplorer.util.SyncLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class PipeTransferStderrTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun resetState() {
        setLogging(false)
        SyncLog.delete(context)
    }

    @After
    fun clearState() {
        setLogging(false)
        SyncLog.delete(context)
    }

    private fun setLogging(enabled: Boolean) {
        PreferenceManager
            .getDefaultSharedPreferences(context)
            .edit()
            .putBoolean(context.getString(ca.pkay.rcloneexplorer.R.string.pref_key_logs), enabled)
            .commit()
    }

    private fun fileSystem(
        process: Process,
        executor: ProcessExecutor = ProcessExecutor { _, _ -> process },
    ): RcloneFileSystem {
        val runner = RcloneProcessRunner(context, executor)
        return RcloneFileSystem(context, runner)
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun largeDiagnostic(): ByteArray = "transfer diagnostic line\n".repeat(20_000).toByteArray()

    private fun payload(size: Int): ByteArray = ByteArray(size) { ((it * 17) % 251).toByte() }

    @Test(timeout = 10_000)
    fun downloadDrainsLargeStderrWithLoggingDisabledAndPreservesPayload() {
        val stderrBytes = largeDiagnostic()
        val payload = payload(300_000)
        val stderr = TrackingInputStream(stderrBytes)
        val stdout = TrackingInputStream(payload)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = stdout,
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                requireStderrDrained = true,
            )
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            val destination = TrackingOutputStream()
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, destination, CancellationSignal()) {
                    failureMessage = it
                }

            runBlocking { transfer!!.await() }

            assertArrayEquals(payload, destination.written.toByteArray())
            assertNull(failureMessage)
            assertEquals(stderrBytes.size, stderr.consumed.get())
            assertTrue(stderr.closed.get())
            assertEquals(0, process.destroyed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
            assertTrue(SyncLog.getLog(context).isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun uploadDrainsLargeStderrWithLoggingEnabledAndRecordsDiagnostics() {
        setLogging(true)
        val stderrBytes = largeDiagnostic()
        val payload = payload(250_000)
        val stderr = TrackingInputStream(stderrBytes)
        val stdout = TrackingInputStream(ByteArray(0))
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = stdout,
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                requireStderrDrained = true,
            )
        val scope = scope()
        try {
            val sink = fileSystem(process).uploadFromPipe("remote:/file")
            val wrapper = (sink as ProcessBackedStream).process as DiagnosticProcess
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    ByteArrayInputStream(payload),
                    sink,
                    CancellationSignal(),
                ) {
                    failureMessage = it
                }

            runBlocking { transfer!!.await() }

            assertArrayEquals(payload, stdin.written.toByteArray())
            assertTrue(stdin.closed.get())
            assertNull(failureMessage)
            assertEquals(stderrBytes.size, stderr.consumed.get())
            assertTrue(stderr.closed.get())
            assertEquals(0, process.destroyed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
            val logs = SyncLog.getLog(context)
            assertEquals(1, logs.size)
            assertTrue(
                logs.single().optString("content").contains("transfer diagnostic line"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun nonZeroDownloadWithLargeStderrReportsFailureAndDiagnostic() {
        val stderrBytes = "rclone failure detail\n".repeat(20_000).toByteArray()
        val stderr = TrackingInputStream(stderrBytes)
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream("partial".toByteArray()),
                stderr = stderr,
                stdin = TrackingOutputStream(),
                exitCode = 17,
                requireStderrDrained = true,
            )
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            val destination = TrackingOutputStream()
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, destination, CancellationSignal()) {
                    failureMessage = it
                }

            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }

            assertTrue(failure.message!!.contains("17"))
            assertTrue(failure.message!!.contains("rclone failure detail"))
            assertTrue(failureMessage!!.contains("17"))
            assertTrue(failureMessage!!.contains("rclone failure detail"))
            assertEquals("partial", destination.written.toString(Charsets.UTF_8.name()))
            assertTrue(stderr.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun nonZeroUploadWithLargeStderrReportsFailureAndDiagnostic() {
        val stderrBytes = "rclone failure detail\n".repeat(20_000).toByteArray()
        val stderr = TrackingInputStream(stderrBytes)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(ByteArray(0)),
                stderr = stderr,
                stdin = stdin,
                exitCode = 9,
                requireStderrDrained = true,
            )
        val payload = payload(200_000)
        val scope = scope()
        try {
            val sink = fileSystem(process).uploadFromPipe("remote:/file")
            val wrapper = (sink as ProcessBackedStream).process as DiagnosticProcess
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    ByteArrayInputStream(payload),
                    sink,
                    CancellationSignal(),
                ) {
                    failureMessage = it
                }

            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }

            assertTrue(failure.message!!.contains("9"))
            assertTrue(failure.message!!.contains("rclone failure detail"))
            assertTrue(failureMessage!!.contains("9"))
            assertArrayEquals(payload, stdin.written.toByteArray())
            assertTrue(stdin.closed.get())
            assertTrue(stderr.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun nonZeroDownloadWithSensitiveDiagnosticFallsBackToExitCodeMessage() {
        val stderr =
            TrackingInputStream(
                "Authorization: Bearer super-secret-value\n".repeat(50).toByteArray(),
            )
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(ByteArray(0)),
                stderr = stderr,
                stdin = TrackingOutputStream(),
                exitCode = 5,
                requireStderrDrained = true,
            )
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            val destination = TrackingOutputStream()
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, destination, CancellationSignal()) {
                    failureMessage = it
                }

            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }

            assertEquals("rclone process exited with code 5", failure.message)
            assertEquals("rclone process exited with code 5", failureMessage)
            assertFalse(failure.message!!.contains("super-secret-value"))
            assertFalse(failure.message!!.contains("[redacted]"))
            assertTrue(stderr.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingDownloadWithBlockingStderrDestroysProcessAndStopsReader() {
        val stdoutReadStarted = CountDownLatch(1)
        val stderrReadStarted = CountDownLatch(1)
        val stdout = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stdoutReadStarted)
        val stderr = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stderrReadStarted)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = stdout,
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                waitForBlocks = true,
            )
        val signal = CancellationSignal()
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            val destination = TrackingOutputStream()
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, destination, signal) {
                    failureMessage = it
                }
            assertTrue(stdoutReadStarted.await(3, TimeUnit.SECONDS))
            assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
            assertTrue(wrapper.diagnosticReaderAlive())

            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }

            assertTrue(process.destroyed.get() >= 1)
            assertTrue(stdout.closed.get())
            assertTrue(stderr.closed.get())
            assertTrue(stdin.closed.get())
            assertTrue(destination.closed.get())
            assertTrue(failureMessage != null)
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingUploadWithBlockingStderrDestroysProcessAndStopsReader() {
        val sourceReadStarted = CountDownLatch(1)
        val stderrReadStarted = CountDownLatch(1)
        val source = TrackingInputStream(ByteArray(0), blockUntilClosed = true, sourceReadStarted)
        val stderr = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stderrReadStarted)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(ByteArray(0)),
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                waitForBlocks = true,
            )
        val signal = CancellationSignal()
        val scope = scope()
        try {
            val sink = fileSystem(process).uploadFromPipe("remote:/file")
            val wrapper = (sink as ProcessBackedStream).process as DiagnosticProcess
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, sink, signal) {
                    failureMessage = it
                }
            assertTrue(sourceReadStarted.await(3, TimeUnit.SECONDS))
            assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
            assertTrue(wrapper.diagnosticReaderAlive())

            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }

            assertTrue(process.destroyed.get() >= 1)
            assertTrue(source.closed.get())
            assertTrue(stderr.closed.get())
            assertTrue(stdin.closed.get())
            assertTrue(failureMessage != null)
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingDownloadEscalatesToForceKillWhenChildIgnoresDestroy() {
        val stderrReadStarted = CountDownLatch(1)
        val stdout = TrackingInputStream(ByteArray(0))
        val stderr = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stderrReadStarted)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = stdout,
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                waitForBlocks = true,
                ignoreDestroy = true,
            )
        val signal = CancellationSignal()
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            val destination = TrackingOutputStream()
            val transfer =
                PipeTransfer(scope).start(source, destination, signal) {}

            assertTrue(stderrReadStarted.await(3, TimeUnit.SECONDS))
            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }

            assertTrue(process.destroyed.get() >= 1)
            assertTrue(process.forceDestroys.get() >= 1)
            assertTrue(stdout.closed.get())
            assertTrue(stderr.closed.get())
            assertTrue(stdin.closed.get())
            assertTrue(destination.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun clientDisconnectWithLargeStderrFailsAndDestroysProcess() {
        val stderrReadStarted = CountDownLatch(1)
        val stdout = TrackingInputStream(ByteArray(100_000))
        val stderr = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stderrReadStarted)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = stdout,
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                waitForBlocks = true,
            )
        val destination = FailingOutputStream()
        val scope = scope()
        try {
            val source = fileSystem(process).downloadToPipe("remote:/file")
            val wrapper = (source as ProcessBackedStream).process as DiagnosticProcess
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(source, destination, CancellationSignal()) {
                    failureMessage = it
                }

            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }

            assertTrue(failure.message!!.contains("client disconnected"))
            assertTrue(failureMessage!!.contains("client disconnected"))
            assertTrue(process.destroyed.get() >= 1)
            assertTrue(stdout.closed.get())
            assertTrue(stderr.closed.get())
            assertTrue(stdin.closed.get())
            assertTrue(destination.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun sourceDisconnectDuringUploadWithLargeStderrFailsAndDestroysProcess() {
        val stderrReadStarted = CountDownLatch(1)
        val stderr = TrackingInputStream(ByteArray(0), blockUntilClosed = true, stderrReadStarted)
        val stdin = TrackingOutputStream()
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(ByteArray(0)),
                stderr = stderr,
                stdin = stdin,
                exitCode = 0,
                waitForBlocks = true,
            )
        val scope = scope()
        try {
            val sink = fileSystem(process).uploadFromPipe("remote:/file")
            val wrapper = (sink as ProcessBackedStream).process as DiagnosticProcess
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    FailingInputStream(),
                    sink,
                    CancellationSignal(),
                ) {
                    failureMessage = it
                }

            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }

            assertTrue(failure.message!!.contains("client disconnected"))
            assertTrue(failureMessage!!.contains("client disconnected"))
            assertTrue(process.destroyed.get() >= 1)
            assertTrue(stderr.closed.get())
            assertTrue(stdin.closed.get())
            assertTrue(wrapper.awaitDiagnosticReader(1_000))
            assertFalse(wrapper.diagnosticReaderAlive())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun completedPipeTransferReleasesUnclaimedStderrSpoolFile() {
        val directory =
            File(context.cacheDir, "pipe-spool-${System.nanoTime()}").apply {
                assertTrue(mkdirs())
            }
        val stderr = TrackingInputStream(largeDiagnostic())
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(payload(16_384)),
                stderr = stderr,
                stdin = TrackingOutputStream(),
                exitCode = 0,
                requireStderrDrained = true,
            )
        val scope = scope()
        try {
            val source =
                fileSystem(
                    process,
                    ProcessExecutor({ _, _ -> process }, directory),
                ).downloadToPipe("remote:/file")
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    source,
                    TrackingOutputStream(),
                    CancellationSignal(),
                ) {
                    failureMessage = it
                }

            runBlocking { transfer!!.await() }

            assertNull(failureMessage)
            assertTrue(
                "expected spool to be released, remaining=${directory.listFiles()?.toList()}",
                directory.listFiles().orEmpty().isEmpty(),
            )
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Test(timeout = 10_000)
    fun cancelledPipeTransferReleasesUnclaimedStderrSpoolFile() {
        val directory =
            File(context.cacheDir, "pipe-spool-cancel-${System.nanoTime()}").apply {
                assertTrue(mkdirs())
            }
        val process =
            StreamedFakeProcess(
                stdout = TrackingInputStream(ByteArray(0)),
                stderr = TrackingInputStream(largeDiagnostic()),
                stdin = TrackingOutputStream(),
                exitCode = 0,
                waitForBlocks = true,
            )
        val signal = CancellationSignal()
        val scope = scope()
        try {
            val source =
                fileSystem(
                    process,
                    ProcessExecutor({ _, _ -> process }, directory),
                ).downloadToPipe("remote:/file")
            val transfer = PipeTransfer(scope).start(source, TrackingOutputStream(), signal) {}
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (directory.listFiles().orEmpty().isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(10)
            }
            assertTrue("expected spool before cancellation", directory.listFiles().orEmpty().isNotEmpty())

            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }

            assertTrue(
                "expected spool release after cancellation, remaining=${directory.listFiles()?.toList()}",
                directory.listFiles().orEmpty().isEmpty(),
            )
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Suppress("LongParameterList")
    private class StreamedFakeProcess(
        private val stdout: InputStream,
        private val stderr: TrackingInputStream,
        private val stdin: OutputStream,
        private val exitCode: Int,
        private val requireStderrDrained: Boolean = false,
        private val waitForBlocks: Boolean = false,
        private val ignoreDestroy: Boolean = false,
    ) : Process() {
        val destroyed = AtomicInteger()
        val forceDestroys = AtomicInteger()
        private val destroyLatch = CountDownLatch(1)

        @Volatile
        private var exited = !waitForBlocks

        override fun getOutputStream(): OutputStream = stdin

        override fun getInputStream(): InputStream = stdout

        override fun getErrorStream(): InputStream = stderr

        override fun waitFor(): Int {
            if (waitForBlocks) {
                destroyLatch.await()
            } else if (requireStderrDrained) {
                check(stderr.eof.await(5, TimeUnit.SECONDS)) {
                    "stderr was not drained before waitFor"
                }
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
            if (ignoreDestroy) return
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

    private class TrackingInputStream(
        private val bytes: ByteArray,
        private val blockUntilClosed: Boolean = false,
        private val readStarted: CountDownLatch? = null,
    ) : InputStream() {
        val consumed = AtomicInteger()
        val closed = AtomicBoolean(false)
        val eof = CountDownLatch(1)
        private val closeLatch = CountDownLatch(1)
        private val position = AtomicInteger()
        private val readStartedSignal = readStarted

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
            readStartedSignal?.countDown()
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
        val written = ByteArrayOutputStream()
        val closed = AtomicBoolean(false)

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

    private class FailingInputStream : InputStream() {
        override fun read(): Int = throw IOException("client disconnected")

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = throw IOException("client disconnected")
    }

    private class FailingOutputStream : OutputStream() {
        val closed = AtomicBoolean(false)

        override fun write(b: Int): Unit = throw IOException("client disconnected")

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Unit = throw IOException("client disconnected")

        override fun close() {
            closed.set(true)
        }
    }
}
