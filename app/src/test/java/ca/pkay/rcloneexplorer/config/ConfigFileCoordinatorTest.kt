package ca.pkay.rcloneexplorer.config

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ConfigFileCoordinatorTest {
    @Test
    fun nestedTransactionsInSameCoroutineReuseActiveTransaction() =
        runBlocking {
            val result =
                ConfigFileCoordinator.withTransaction {
                    ConfigFileCoordinator.withTransaction {
                        withContext(NonCancellable) {
                            ConfigFileCoordinator.withTransaction { "ok" }
                        }
                    }
                }

            assertEquals("ok", result)
        }

    @Test
    fun nestedTransactionsAcrossDispatchersReuseActiveTransaction() =
        runBlocking {
            val result =
                ConfigFileCoordinator.withTransaction {
                    withContext(Dispatchers.IO) {
                        ConfigFileCoordinator.withTransaction { "ok" }
                    }
                }

            assertEquals("ok", result)
        }

    @Test
    fun cancellingTransactionBlockReleasesLock() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val job =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            entered.await()
            withTimeout(2_000) { job.cancelAndJoin() }

            val result =
                withTimeout(2_000) {
                    ConfigFileCoordinator.withTransaction { "available" }
                }
            assertEquals("available", result)
        }

    @Test
    fun runInterruptibleIoMapsActiveInterruptionToIOExceptionAndRestoresInterruptFlag() {
        try {
            val thrown =
                assertThrows(IOException::class.java) {
                    runBlocking {
                        ConfigFileCoordinator.runInterruptibleIo<Unit> {
                            throw InterruptedException("injected interruption")
                        }
                    }
                }

            assertTrue(thrown.cause is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun runInterruptibleIoMapsNestedInterruptedCancellationToIOExceptionAndRestoresInterruptFlag() {
        try {
            val interrupted = InterruptedException("nested interruption")
            val inner = CancellationException("inner").also { it.initCause(interrupted) }
            val outer = CancellationException("outer").also { it.initCause(inner) }
            val thrown =
                assertThrows(IOException::class.java) {
                    runBlocking {
                        ConfigFileCoordinator.runInterruptibleIo<Unit> {
                            throw outer
                        }
                    }
                }

            assertTrue(thrown.cause === interrupted)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun runInterruptibleIoPropagatesCancellationAsCancellationException() =
        runBlocking {
            val stream = BlockingInputStream()
            val cancellation = CompletableDeferred<CancellationException>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        ConfigFileCoordinator.runInterruptibleIo { stream.read(ByteArray(1)) }
                        error("Expected cancellation")
                    } catch (e: CancellationException) {
                        cancellation.complete(e)
                        throw e
                    }
                }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(cancellation.isCompleted)
            } finally {
                stream.release()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun runInterruptibleIoPropagatesInterruptedCancellationAsCancellationException() =
        runBlocking {
            val started = CountDownLatch(1)
            val cancellation = CompletableDeferred<CancellationException>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        ConfigFileCoordinator.runInterruptibleIo<Unit> {
                            started.countDown()
                            CountDownLatch(1).await()
                        }
                        error("Expected cancellation")
                    } catch (e: CancellationException) {
                        cancellation.complete(e)
                        throw e
                    }
                }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(cancellation.isCompleted)
            } finally {
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun openInterruptibleIoClosesResourceWhenCancelledBeforeReturn() =
        runBlocking {
            val opened = CountDownLatch(1)
            val release = CountDownLatch(1)
            val closed = CountDownLatch(1)
            val cancellation = CompletableDeferred<CancellationException>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        ConfigFileCoordinator.openInterruptibleIo {
                            opened.countDown()
                            awaitIgnoringInterrupt(release)
                            Closeable { closed.countDown() }
                        }
                        error("Expected cancellation")
                    } catch (e: CancellationException) {
                        cancellation.complete(e)
                        throw e
                    }
                }
            try {
                assertTrue(opened.await(5, TimeUnit.SECONDS))
                job.cancel()
                release.countDown()
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(closed.await(5, TimeUnit.SECONDS))
                assertTrue(cancellation.isCompleted)
            } finally {
                release.countDown()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun openInterruptibleIoPreservesCancellationWhenCleanupCloseThrows() =
        runBlocking {
            val opened = CountDownLatch(1)
            val release = CountDownLatch(1)
            val closeAttempted = CountDownLatch(1)
            val closeFailure = TrackedCloseError(1)
            val originalCancellation = TrackedCancellationException(1)
            val caught = CompletableDeferred<Throwable>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        ConfigFileCoordinator.openInterruptibleIo {
                            opened.countDown()
                            awaitIgnoringInterrupt(release)
                            Closeable {
                                closeAttempted.countDown()
                                throw closeFailure
                            }
                        }
                        error("Expected cancellation")
                    } catch (e: Throwable) {
                        caught.complete(e)
                        throw e
                    }
                }
            try {
                assertTrue(opened.await(5, TimeUnit.SECONDS))
                job.cancel(originalCancellation)
                release.countDown()
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(closeAttempted.await(5, TimeUnit.SECONDS))
                val thrown = withTimeout(2_000) { caught.await() }
                assertTrue(thrown === originalCancellation)
                assertTrue(thrown.suppressed.single() === closeFailure)
            } finally {
                release.countDown()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun withCloseOnCancellationSuppressesCloseErrorWhenCancelled() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val closeAttempted = CountDownLatch(1)
            val closeFailure = AssertionError("injected close failure")
            val cancellation = CompletableDeferred<CancellationException>()
            val job =
                launch(Dispatchers.Default) {
                    try {
                        ConfigFileCoordinator.withCloseOnCancellation(
                            Closeable {
                                closeAttempted.countDown()
                                throw closeFailure
                            },
                        ) {
                            entered.complete(Unit)
                            awaitCancellation()
                        }
                        error("Expected cancellation")
                    } catch (e: CancellationException) {
                        cancellation.complete(e)
                        throw e
                    }
                }
            try {
                withTimeout(5_000) { entered.await() }
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(closeAttempted.await(5, TimeUnit.SECONDS))
                assertTrue(cancellation.isCompleted)
            } finally {
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun copyStreamCancellableClosesInterruptIgnoringStreamOnCancellation() =
        runBlocking {
            val stream = InterruptIgnoringInputStream()
            val target = File.createTempFile("config-copy-", ".tmp")
            val job = launch(Dispatchers.Default) { ConfigFileCoordinator.copyStreamCancellable(stream, target) }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                stream.close()
                target.delete()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun readTextCancellableClosesInterruptIgnoringReaderOnCancellation() =
        runBlocking {
            val reader = InterruptIgnoringReader()
            val job = launch(Dispatchers.Default) { ConfigFileCoordinator.readTextCancellable(reader) }
            try {
                assertTrue(reader.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(reader.closed.await(5, TimeUnit.SECONDS))
            } finally {
                reader.close()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun copyStreamCancellableCancelsBlockedReadAndDeletesPartialTarget() =
        runBlocking {
            val stream = BlockingInputStream()
            val target = File.createTempFile("config-copy-", ".tmp")
            val job = launch(Dispatchers.Default) { ConfigFileCoordinator.copyStreamCancellable(stream, target) }
            try {
                assertTrue(stream.readStarted.await(5, TimeUnit.SECONDS))
                assertTrue(target.exists())
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(stream.interrupted.get())
                assertTrue(stream.closed.await(5, TimeUnit.SECONDS))
                assertFalse(target.exists())
            } finally {
                stream.release()
                target.delete()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun readTextCancellableCancelsBlockedReader() =
        runBlocking {
            val reader = BlockingReader()
            val job = launch(Dispatchers.Default) { ConfigFileCoordinator.readTextCancellable(reader) }
            try {
                assertTrue(reader.readStarted.await(5, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(job.isCancelled)
                assertTrue(reader.interrupted.get())
                assertTrue(reader.closed.await(5, TimeUnit.SECONDS))
            } finally {
                reader.release()
                withTimeout(5_000) { job.cancelAndJoin() }
            }
        }

    @Test
    fun cancelledWaiterNeverRunsTransactionBlock() =
        runBlocking {
            val holderEntered = CompletableDeferred<Unit>()
            val releaseHolder = CompletableDeferred<Unit>()
            val holder =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction {
                        holderEntered.complete(Unit)
                        releaseHolder.await()
                    }
                }
            holderEntered.await()

            val waiting = CountDownLatch(1)
            val ran = AtomicBoolean(false)
            val waiter =
                launch(Dispatchers.Default) {
                    ConfigFileCoordinator.withTransaction(onWait = { waiting.countDown() }) {
                        ran.set(true)
                    }
                }
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            waiter.cancelAndJoin()
            releaseHolder.complete(Unit)
            holder.join()

            assertFalse(ran.get())
            assertTrue(ConfigFileCoordinator.withTransaction { true })
        }

    private fun awaitIgnoringInterrupt(latch: CountDownLatch) {
        while (true) {
            try {
                latch.await()
                return
            } catch (_: InterruptedException) {
                // Keep waiting until the test releases the latch.
            }
        }
    }

    private class TrackedCancellationException(
        val token: Int,
    ) : CancellationException("requested cancellation $token")

    private class TrackedCloseError(
        val token: Int,
    ) : AssertionError("injected open-close failure $token")

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            readStarted.countDown()
            return try {
                release.await()
                -1
            } catch (e: InterruptedException) {
                interrupted.set(true)
                throw IOException("read interrupted", e)
            }
        }

        override fun close() {
            closed.countDown()
        }

        fun release() {
            release.countDown()
        }
    }

    private class BlockingReader : Reader() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(
            cbuf: CharArray,
            off: Int,
            len: Int,
        ): Int {
            if (len == 0) return 0
            readStarted.countDown()
            return try {
                release.await()
                -1
            } catch (e: InterruptedException) {
                interrupted.set(true)
                throw IOException("read interrupted", e)
            }
        }

        override fun close() {
            closed.countDown()
        }

        fun release() {
            release.countDown()
        }
    }

    private class InterruptIgnoringInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val lock = Object()
        private var released = false

        override fun read(): Int {
            val buffer = ByteArray(1)
            val count = read(buffer, 0, 1)
            return if (count < 0) -1 else buffer[0].toInt() and 0xFF
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            readStarted.countDown()
            synchronized(lock) {
                while (!released) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // Deliberately ignore interruption; only close() unblocks this read.
                    }
                }
            }
            return -1
        }

        override fun close() {
            synchronized(lock) {
                released = true
                lock.notifyAll()
            }
            closed.countDown()
        }
    }

    private class InterruptIgnoringReader : Reader() {
        val readStarted = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val lock = Object()
        private var released = false

        override fun read(
            cbuf: CharArray,
            off: Int,
            len: Int,
        ): Int {
            if (len == 0) return 0
            readStarted.countDown()
            synchronized(lock) {
                while (!released) {
                    try {
                        lock.wait()
                    } catch (_: InterruptedException) {
                        // Deliberately ignore interruption; only close() unblocks this read.
                    }
                }
            }
            return -1
        }

        override fun close() {
            synchronized(lock) {
                released = true
                lock.notifyAll()
            }
            closed.countDown()
        }
    }
}
