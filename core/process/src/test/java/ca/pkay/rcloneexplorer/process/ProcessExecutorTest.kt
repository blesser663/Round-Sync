package ca.pkay.rcloneexplorer.process

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProcessExecutorTest {
    private class ControllableProcess(
        private val throwOnDestroy: Boolean = false,
    ) : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val waitStarted = CountDownLatch(1)
        val exited = CountDownLatch(1)
        val inputClosed = CountDownLatch(1)
        val errorClosed = CountDownLatch(1)
        private val output = ByteArrayOutputStream()
        private val input = BlockingInputStream(inputClosed)
        private val error = BlockingInputStream(errorClosed)

        fun finish() {
            exited.countDown()
            input.close()
            error.close()
        }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = error

        override fun waitFor(): Int {
            waitStarted.countDown()
            exited.await()
            return 0
        }

        override fun exitValue(): Int {
            if (exited.count == 0L) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
            if (throwOnDestroy) error("destroy failed")
            exited.countDown()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            if (throwOnDestroy) error("force destroy failed")
            exited.countDown()
            return this
        }
    }

    private class StubbornProcess(
        private val throwOnDestroy: Boolean,
        private val throwOnForcible: Boolean,
    ) : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val waitStarted = CountDownLatch(1)
        val waitReturned = CountDownLatch(1)
        val inputClosed = CountDownLatch(1)
        val errorClosed = CountDownLatch(1)
        private val output = ByteArrayOutputStream()
        private val input = BlockingInputStream(inputClosed)
        private val error = BlockingInputStream(errorClosed)

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = error

        override fun waitFor(): Int {
            waitStarted.countDown()
            try {
                CountDownLatch(1).await()
                return 0
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } finally {
                waitReturned.countDown()
            }
        }

        override fun exitValue(): Int = throw IllegalThreadStateException()

        override fun destroy() {
            destroys.incrementAndGet()
            if (throwOnDestroy) error("destroy failed")
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            if (throwOnForcible) error("force destroy failed")
            return this
        }
    }

    private class FlakyDestroyProcess : Process() {
        var fail = true
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val inputClosed = CountDownLatch(1)
        val errorClosed = CountDownLatch(1)
        private val output = ByteArrayOutputStream()
        private val input = BlockingInputStream(inputClosed)
        private val error = BlockingInputStream(errorClosed)

        @Volatile private var exited = false

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = error

        override fun waitFor(): Int = 0

        override fun exitValue(): Int {
            if (exited) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
            if (fail) error("destroy failed")
            exited = true
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            if (fail) error("force destroy failed")
            exited = true
            return this
        }
    }

    private class EscalatingProcess : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val inputClosed = CountDownLatch(1)
        val errorClosed = CountDownLatch(1)
        private val input = BlockingInputStream(inputClosed)
        private val error = BlockingInputStream(errorClosed)

        @Volatile private var exited = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = error

        override fun waitFor(): Int = 0

        override fun exitValue(): Int {
            if (exited) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            exited = true
            return this
        }
    }

    private class BlockingInputStream(
        private val closed: CountDownLatch,
    ) : InputStream() {
        @Volatile private var isClosed = false

        override fun read(): Int {
            awaitClose()
            return -1
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            awaitClose()
            return -1
        }

        private fun awaitClose() {
            try {
                closed.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("interrupted")
            }
            if (!isClosed) throw IOException("stream unavailable")
        }

        override fun close() {
            isClosed = true
            closed.countDown()
        }
    }

    @Test(timeout = 10000)
    fun drainsStderrBeforeStdoutAndScopesExitSix() {
        val result =
            ProcessExecutor().capture(
                arrayOf("sh", "-c", "head -c 262144 /dev/zero >&2; echo '[]'; exit 6"),
            )
        assertEquals("[]", result.text.trim())
        assertTrue(result.diagnostic.length <= 1024)
        assertFalse(result.accepted())
        assertTrue(result.accepted(localListing = true))
    }

    @Test(timeout = 10000)
    fun cancelDestroysChildEvenDuringStart() {
        val started = CountDownLatch(1)
        val request = ProcessRequest()
        val pool = Executors.newSingleThreadExecutor()
        val child = ProcessBuilder("sleep", "30").start()
        val executor =
            ProcessExecutor { _, _ ->
                started.countDown()
                child
            }
        try {
            val run =
                pool.submit<Boolean> {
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

    @Test(timeout = 10000)
    fun suspendingCaptureCancellationDestroysChild() =
        runBlocking {
            val started = CountDownLatch(1)
            val child = ProcessBuilder("sleep", "30").start()
            val executor =
                ProcessExecutor { _, _ ->
                    started.countDown()
                    child
                }
            try {
                val job =
                    launch(Dispatchers.Default) {
                        runCatching {
                            executor.captureCancellable(arrayOf("sleep"))
                        }
                    }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                withTimeout(3_000) { job.cancelAndJoin() }
                assertTrue(child.waitFor(2, TimeUnit.SECONDS))
            } finally {
                child.destroy()
            }
        }

    @Test(timeout = 10000)
    fun timeoutDestroysChildAndFails() {
        val timeout =
            assertThrows(IOException::class.java) {
                ProcessExecutor().capture(
                    arrayOf("sh", "-c", "sleep 5"),
                    timeoutMillis = 100,
                )
            }
        assertEquals("Native command timed out", timeout.message)
    }

    @Test(timeout = 10000)
    fun processRequestAttachAndCancelNeverLoseTheChild() {
        val first = ProcessBuilder("sleep", "30").start()
        val second = ProcessBuilder("sleep", "30").start()
        val third = ProcessBuilder("sleep", "30").start()
        try {
            val beforeAttach = ProcessRequest()
            beforeAttach.cancel()
            assertFalse(beforeAttach.attach(first))
            assertTrue(first.waitFor(1, TimeUnit.SECONDS))

            val afterAttach = ProcessRequest()
            assertTrue(afterAttach.attach(second))
            afterAttach.cancel()
            assertTrue(second.waitFor(1, TimeUnit.SECONDS))

            val concurrent = ProcessRequest()
            val start = CountDownLatch(1)
            val cancel =
                Thread {
                    start.await()
                    concurrent.cancel()
                }
            cancel.start()
            start.countDown()
            concurrent.attach(third)
            cancel.join()
            assertTrue(third.waitFor(2, TimeUnit.SECONDS))
        } finally {
            first.destroy()
            second.destroy()
            third.destroy()
        }
    }

    @Test(timeout = 10000)
    fun cancelBetweenSpawnAndAttachDestroysChildAndFailsCapture() {
        val request = ProcessRequest()
        val child = ProcessBuilder("sleep", "30").start()
        val executor =
            ProcessExecutor { _, _ ->
                request.cancel()
                child
            }
        try {
            assertThrows(InterruptedException::class.java) {
                executor.capture(arrayOf("sleep"), request = request)
            }
            assertTrue(child.waitFor(1, TimeUnit.SECONDS))
        } finally {
            child.destroy()
        }
    }

    @Test(timeout = 10000)
    fun timeoutDestroysChildClosesStreamsAndReturnsPromptly() {
        val process = ControllableProcess()
        val executor = ProcessExecutor { _, _ -> process }
        val timeout =
            assertThrows(IOException::class.java) {
                executor.capture(arrayOf("fake"), timeoutMillis = 50)
            }
        assertEquals("Native command timed out", timeout.message)
        assertTrue(process.destroys.get() >= 1)
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
    }

    @Test(timeout = 10000)
    fun timeoutUnblocksStreamsWhenProcessExitsWithoutClosingThem() {
        val inputClosed = CountDownLatch(1)
        val errorClosed = CountDownLatch(1)
        val destroys = AtomicInteger()
        val process =
            object : Process() {
                private val output = ByteArrayOutputStream()
                private val input = BlockingInputStream(inputClosed)
                private val error = BlockingInputStream(errorClosed)

                override fun getOutputStream(): OutputStream = output

                override fun getInputStream(): InputStream = input

                override fun getErrorStream(): InputStream = error

                override fun waitFor(): Int = 0

                override fun exitValue(): Int = 0

                override fun destroy() {
                    destroys.incrementAndGet()
                }
            }
        val executor = ProcessExecutor { _, _ -> process }
        val timeout =
            assertThrows(IOException::class.java) {
                executor.capture(arrayOf("fake"), timeoutMillis = 50)
            }
        assertEquals("Native command timed out", timeout.message)
        assertTrue(destroys.get() >= 1)
        assertTrue(inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(errorClosed.await(1, TimeUnit.SECONDS))
    }

    @Test(timeout = 10000)
    fun timeoutReturnsPromptlyAndStopsWaiterWhenDestroyIsNoOp() {
        val process = StubbornProcess(throwOnDestroy = false, throwOnForcible = false)
        val startedAt = System.nanoTime()
        val timeout =
            assertThrows(IOException::class.java) {
                ProcessExecutor { _, _ -> process }.capture(
                    arrayOf("fake"),
                    timeoutMillis = 50,
                )
            }
        assertEquals("Native command timed out", timeout.message)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) < 2000)
        assertTrue(process.destroys.get() >= 1)
        assertTrue(process.forceDestroys.get() >= 1)
        assertTrue(process.waitStarted.await(1, TimeUnit.SECONDS))
        assertTrue(process.waitReturned.await(1, TimeUnit.SECONDS))
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
    }

    @Test(timeout = 10000)
    fun timeoutReturnsPromptlyAndStopsWaiterWhenDestroyThrows() {
        val process = StubbornProcess(throwOnDestroy = true, throwOnForcible = true)
        val startedAt = System.nanoTime()
        val timeout =
            assertThrows(IOException::class.java) {
                ProcessExecutor { _, _ -> process }.capture(
                    arrayOf("fake"),
                    timeoutMillis = 50,
                )
            }
        assertEquals("Native command timed out", timeout.message)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) < 2000)
        assertTrue(process.destroys.get() >= 1)
        assertTrue(process.forceDestroys.get() >= 1)
        assertTrue(process.waitStarted.await(1, TimeUnit.SECONDS))
        assertTrue(process.waitReturned.await(1, TimeUnit.SECONDS))
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
    }

    @Test(timeout = 10000)
    fun requestCancellationReturnsPromptlyWhenDestroyIsNoOp() {
        val process = StubbornProcess(throwOnDestroy = false, throwOnForcible = false)
        val executor = ProcessExecutor { _, _ -> process }
        val request = ProcessRequest()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val run =
                pool.submit<Result<ProcessExecutor.Output>> {
                    runCatching { executor.capture(arrayOf("fake"), request = request) }
                }
            assertTrue(process.waitStarted.await(3, TimeUnit.SECONDS))
            request.cancel()
            val result = run.get(2, TimeUnit.SECONDS)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is InterruptedException)
            assertTrue(process.destroys.get() >= 1)
            assertTrue(process.forceDestroys.get() >= 1)
            assertTrue(process.waitReturned.await(1, TimeUnit.SECONDS))
            assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
            assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test(timeout = 10000)
    fun daemonDestroyRetriesAfterFirstFailureAndEscalates() {
        val process = FlakyDestroyProcess()
        val executor = ProcessExecutor { _, _ -> process }
        val daemon = executor.daemon(arrayOf("fake"), emptyArray())

        daemon.destroy()

        assertEquals(1, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))

        process.fail = false
        daemon.destroy()

        assertEquals(2, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))

        daemon.destroy()
        assertEquals(2, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
    }

    @Test(timeout = 10000)
    fun daemonDestroyEscalatesWhenDelegateStaysAlive() {
        val process = EscalatingProcess()
        val executor = ProcessExecutor { _, _ -> process }
        val daemon = executor.daemon(arrayOf("fake"), emptyArray())

        daemon.destroy()

        assertEquals(1, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))

        daemon.destroy()
        assertEquals(1, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
    }

    @Test(timeout = 10000)
    fun daemonDestroyRetriesWhenForceDestroyThrowsAndProcessStaysAlive() {
        val process = StubbornProcess(throwOnDestroy = false, throwOnForcible = true)
        val executor = ProcessExecutor { _, _ -> process }
        val daemon = executor.daemon(arrayOf("fake"), emptyArray())

        daemon.destroy()

        assertEquals(1, process.destroys.get())
        assertEquals(1, process.forceDestroys.get())
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))

        daemon.destroy()

        assertEquals(2, process.destroys.get())
        assertEquals(2, process.forceDestroys.get())
    }

    @Test(timeout = 10000)
    fun daemonDestroyRetriesWhenForceDestroyIsUnavailable() {
        val process = StubbornProcess(throwOnDestroy = false, throwOnForcible = false)
        val executor =
            ProcessExecutor(
                spawn = { _, _ -> process },
                forceDestroyer = { false },
            )
        val daemon = executor.daemon(arrayOf("fake"), emptyArray())

        daemon.destroy()

        assertEquals(1, process.destroys.get())
        assertEquals(0, process.forceDestroys.get())
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))

        daemon.destroy()

        assertEquals(2, process.destroys.get())
        assertEquals(0, process.forceDestroys.get())
    }

    @Test(timeout = 10000)
    fun requestCancellationDestroysChildAndClosesStreams() {
        val process = ControllableProcess()
        val executor = ProcessExecutor { _, _ -> process }
        val request = ProcessRequest()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val run =
                pool.submit<Boolean> {
                    runCatching { executor.capture(arrayOf("fake"), request = request) }.isFailure
                }
            assertTrue(process.waitStarted.await(3, TimeUnit.SECONDS))
            request.cancel()
            assertTrue(run.get(4, TimeUnit.SECONDS))
            assertTrue(process.destroys.get() >= 1)
            assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
            assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test(timeout = 10000)
    fun destroyFailureDoesNotBreakCancellationOrCaptureCleanup() {
        val cancelling = ControllableProcess(throwOnDestroy = true)
        val request = ProcessRequest()
        assertTrue(request.attach(cancelling))
        request.cancel()
        assertEquals(1, cancelling.destroys.get())
        assertEquals(1, cancelling.forceDestroys.get())

        val completed = ControllableProcess(throwOnDestroy = true)
        completed.finish()
        val executor = ProcessExecutor { _, _ -> completed }
        val result = executor.capture(arrayOf("fake"))
        assertEquals(0, result.code)
        assertTrue(completed.destroys.get() >= 1)
    }

    @Test(timeout = 10000)
    fun destroyingDaemonReleasesDrainsAndClosesStreams() {
        val process = ControllableProcess()
        val executor = ProcessExecutor { _, _ -> process }
        val daemon = executor.daemon(arrayOf("fake"), emptyArray())
        daemon.destroy()
        assertTrue(process.destroys.get() >= 1)
        assertTrue(process.inputClosed.await(1, TimeUnit.SECONDS))
        assertTrue(process.errorClosed.await(1, TimeUnit.SECONDS))
    }

    @Test(timeout = 10000)
    fun eachExecutionBoundarySpawnsExactlyOneNativeProcess() {
        val spawns = AtomicInteger()
        val executor =
            ProcessExecutor { args, env ->
                spawns.incrementAndGet()
                ProcessBuilder(*args)
                    .also { builder ->
                        builder.environment().clear()
                        builder.environment().putAll(
                            env.associate { entry ->
                                entry.substringBefore("=") to entry.substringAfter("=")
                            },
                        )
                    }.start()
            }
        val capture = executor.capture(arrayOf("sh", "-c", "printf ok"))
        assertEquals("ok", capture.text)
        val stream = executor.stream(arrayOf("sh", "-c", "exit 0"), emptyArray())
        stream.waitFor()
        val daemon = executor.daemon(arrayOf("sh", "-c", "exit 0"), emptyArray())
        daemon.waitFor()
        assertEquals(3, spawns.get())
    }
}
