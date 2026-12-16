package ca.pkay.rcloneexplorer.saf

import android.content.Context
import android.os.CancellationSignal
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rclone.RcloneFileSystem
import ca.pkay.rcloneexplorer.rclone.RcloneProcessRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class PipeTransferTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun fileSystem(process: Process): RcloneFileSystem {
        val runner = RcloneProcessRunner(context, ProcessExecutor { _, _ -> process })
        return RcloneFileSystem(context, runner)
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test(timeout = 10_000)
    fun readPipeFailsWhenRcloneExitsNonZero() {
        val process = FakeProcess(ByteArrayInputStream("partial".toByteArray()), exitCode = 17)
        val destination = TrackingOutputStream()
        val signal = CancellationSignal()
        val scope = scope()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    fileSystem(process).downloadToPipe("remote:/file"),
                    destination,
                    signal,
                ) { failureMessage = it }
            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }
            assertTrue(failure.message!!.contains("17"))
            assertEquals("partial", destination.written.toString(Charsets.UTF_8.name()))
            assertTrue(destination.closed.get())
            assertTrue(failureMessage!!.contains("17"))
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun writePipeFailsWhenRcloneExitsNonZero() {
        val stdin = TrackingOutputStream()
        val process = FakeProcess(ByteArrayInputStream(ByteArray(0)), stdin, exitCode = 9)
        val signal = CancellationSignal()
        val scope = scope()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    ByteArrayInputStream("payload".toByteArray()),
                    fileSystem(process).uploadFromPipe("remote:/file"),
                    signal,
                ) { failureMessage = it }
            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }
            assertTrue(failure.message!!.contains("9"))
            assertEquals("payload", stdin.written.toString(Charsets.UTF_8.name()))
            assertTrue(stdin.closed.get())
            assertTrue(failureMessage!!.contains("9"))
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun writePipeFailureIsRetainedWhenCoroutineFailsBeforeStartReturns() {
        val stdin = TrackingOutputStream()
        val process = FakeProcess(ByteArrayInputStream(ByteArray(0)), stdin, exitCode = 9)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val transfer =
                PipeTransfer(scope).start(
                    ByteArrayInputStream("payload".toByteArray()),
                    fileSystem(process).uploadFromPipe("remote:/file"),
                    CancellationSignal(),
                )
            assertTrue(transfer != null)
            val failure =
                assertThrows(IOException::class.java) {
                    runBlocking { transfer!!.await() }
                }
            assertTrue(failure.message!!.contains("9"))
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun successfulReadAndWritePipesVerifyProcessExit() {
        val readDestination = TrackingOutputStream()
        val readProcess = FakeProcess(ByteArrayInputStream("download".toByteArray()), exitCode = 0)
        val writeStdin = TrackingOutputStream()
        val writeProcess = FakeProcess(ByteArrayInputStream(ByteArray(0)), writeStdin, exitCode = 0)
        val scope = scope()
        try {
            var readFailure: String? = null
            val readTransfer =
                PipeTransfer(scope).start(
                    fileSystem(readProcess).downloadToPipe("remote:/file"),
                    readDestination,
                    CancellationSignal(),
                ) { readFailure = it }
            runBlocking { readTransfer!!.await() }
            assertEquals("download", readDestination.written.toString(Charsets.UTF_8.name()))
            assertNull(readFailure)
            assertFalse(readProcess.destroyed.get())

            var writeFailure: String? = null
            val writeTransfer =
                PipeTransfer(scope).start(
                    ByteArrayInputStream("upload".toByteArray()),
                    fileSystem(writeProcess).uploadFromPipe("remote:/file"),
                    CancellationSignal(),
                ) { writeFailure = it }
            runBlocking { writeTransfer!!.await() }
            assertEquals("upload", writeStdin.written.toString(Charsets.UTF_8.name()))
            assertTrue(writeStdin.closed.get())
            assertNull(writeFailure)
            assertFalse(writeProcess.destroyed.get())
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingReadPipeDestroysProcessAndClosesStreams() {
        val blocking = BlockingInputStream()
        val process = FakeProcess(blocking, waitForBlocks = true)
        val destination = TrackingOutputStream()
        val signal = CancellationSignal()
        val scope = scope()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    fileSystem(process).downloadToPipe("remote:/file"),
                    destination,
                    signal,
                ) { failureMessage = it }
            assertTrue(blocking.readStarted.await(3, TimeUnit.SECONDS))
            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }
            assertTrue(process.destroyed.get())
            assertTrue(destination.closed.get())
            assertTrue(failureMessage != null)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingWritePipeDestroysProcessAndClosesStreams() {
        val blocking = BlockingInputStream()
        val stdin = TrackingOutputStream()
        val process = FakeProcess(ByteArrayInputStream(ByteArray(0)), stdin, waitForBlocks = true)
        val signal = CancellationSignal()
        val scope = scope()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    blocking,
                    fileSystem(process).uploadFromPipe("remote:/file"),
                    signal,
                ) { failureMessage = it }
            assertTrue(blocking.readStarted.await(3, TimeUnit.SECONDS))
            signal.cancel()
            runBlocking { runCatching { transfer!!.await() } }
            assertTrue(process.destroyed.get())
            assertTrue(stdin.closed.get())
            assertTrue(blocking.closed.get())
            assertTrue(failureMessage != null)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun alreadyCanceledSignalStopsProcessAndClosesStreamsImmediately() {
        val stdout = TrackingInputStream()
        val process = FakeProcess(stdout, exitCode = 0)
        val destination = TrackingOutputStream()
        val signal = CancellationSignal()
        val scope = scope()
        try {
            signal.cancel()
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    fileSystem(process).downloadToPipe("remote:/file"),
                    destination,
                    signal,
                ) { failureMessage = it }
            assertNull(transfer)
            assertTrue(process.destroyed.get())
            assertTrue(stdout.closed.get())
            assertTrue(destination.closed.get())
            assertEquals("Transfer cancelled", failureMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun canceledScopeStopsProcessAndClosesStreamsImmediately() {
        val source = TrackingInputStream()
        val stdin = TrackingOutputStream()
        val process = FakeProcess(ByteArrayInputStream(ByteArray(0)), stdin, exitCode = 0)
        val signal = CancellationSignal()
        val scope = scope()
        scope.cancel()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    source,
                    fileSystem(process).uploadFromPipe("remote:/file"),
                    signal,
                ) { failureMessage = it }
            assertNull(transfer)
            assertTrue(process.destroyed.get())
            assertTrue(source.closed.get())
            assertTrue(stdin.closed.get())
            assertEquals("Transfer cancelled", failureMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun cancellingScopeWhileTransferIsBlockedDestroysProcessAndClosesStreams() {
        val blocking = BlockingInputStream()
        val process = FakeProcess(blocking, waitForBlocks = true)
        val destination = TrackingOutputStream()
        val scope = scope()
        try {
            var failureMessage: String? = null
            val transfer =
                PipeTransfer(scope).start(
                    fileSystem(process).downloadToPipe("remote:/file"),
                    destination,
                    CancellationSignal(),
                ) { failureMessage = it }
            assertTrue(blocking.readStarted.await(3, TimeUnit.SECONDS))
            scope.cancel()
            runBlocking { runCatching { transfer!!.await() } }
            assertTrue(blocking.closed.get())
            assertTrue(process.destroyed.get())
            assertTrue(destination.closed.get())
            assertEquals("Transfer cancelled", failureMessage)
        } finally {
            scope.cancel()
        }
    }

    private class TrackingInputStream : InputStream() {
        val closed = AtomicBoolean(false)

        override fun read(): Int = -1

        override fun close() {
            closed.set(true)
        }
    }

    private class FakeProcess(
        private val stdout: InputStream,
        private val stdin: OutputStream = TrackingOutputStream(),
        private val exitCode: Int = 0,
        private val waitForBlocks: Boolean = false,
    ) : Process() {
        val destroyed = AtomicBoolean(false)
        private val destroyedLatch = CountDownLatch(1)
        private val exited = AtomicBoolean(!waitForBlocks)

        override fun getOutputStream(): OutputStream = stdin

        override fun getInputStream(): InputStream = stdout

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int {
            if (waitForBlocks) {
                destroyedLatch.await()
            }
            exited.set(true)
            return exitCode
        }

        override fun exitValue(): Int {
            if (!exited.get() && !destroyed.get()) throw IllegalThreadStateException()
            return exitCode
        }

        override fun destroy() {
            destroyed.set(true)
            exited.set(true)
            destroyedLatch.countDown()
        }

        override fun isAlive(): Boolean = !exited.get() && !destroyed.get()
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

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val closed = AtomicBoolean(false)
        private val closeLatch = CountDownLatch(1)

        override fun read(): Int {
            readStarted.countDown()
            while (true) {
                if (closeLatch.await(10, TimeUnit.MILLISECONDS)) {
                    throw IOException("Stream closed")
                }
            }
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (len == 0) return 0
            return read()
        }

        override fun close() {
            closed.set(true)
            closeLatch.countDown()
        }
    }
}
