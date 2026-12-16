package ca.pkay.rcloneexplorer.config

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
import org.junit.Assert.assertTrue
import org.junit.Test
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

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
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

        fun release() {
            release.countDown()
        }
    }

    private class BlockingReader : Reader() {
        val readStarted = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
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

        override fun close() = Unit

        fun release() {
            release.countDown()
        }
    }
}
