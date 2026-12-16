package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProcessWatcherTest {
    private class FakeProcess(
        private val throwOnDestroy: Boolean = false,
    ) : Process() {
        val destroys = AtomicInteger()
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() {
            destroys.incrementAndGet()
            if (throwOnDestroy) error("destroy failed")
        }
    }

    private class StubbornProcess : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val forceLatch = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile
        private var exited = false

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            forceLatch.await()
            return 137
        }

        override fun exitValue(): Int {
            if (exited) return 137
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            exited = true
            forceLatch.countDown()
            return this
        }
    }

    @Test
    fun unresponsiveProcessIsForceDestroyedAfterGrace() {
        val process = StubbornProcess()
        process.destroyQuietly(graceMillis = 20)

        assertEquals(1, process.destroys.get())
        assertTrue(process.forceLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, process.forceDestroys.get())
    }

    @Test
    fun cancellingWatcherEscalatesToForceDestroyForUnresponsiveProcess() =
        runBlocking {
            val process = StubbornProcess()
            val entered = CompletableDeferred<Unit>()
            val job =
                launch {
                    watchProcess(process, destroyGraceMillis = 20) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            entered.await()
            job.cancelAndJoin()

            assertEquals(1, process.destroys.get())
            assertTrue(process.forceLatch.await(2, TimeUnit.SECONDS))
            assertEquals(1, process.forceDestroys.get())
        }

    @Test
    fun blockFailureDestroysProcessAndKeepsOriginalFailure() =
        runTest {
            val process = FakeProcess()
            val failure =
                runCatching {
                    watchProcess(process) { error("block failed") }
                }.exceptionOrNull()

            assertEquals("block failed", failure?.message)
            assertEquals(1, process.destroys.get())
        }

    @Test
    fun cancellingWatcherDestroysProcess() =
        runBlocking {
            val process = FakeProcess()
            val entered = CompletableDeferred<Unit>()
            val job =
                launch {
                    watchProcess(process) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            entered.await()
            job.cancelAndJoin()
            assertEquals(1, process.destroys.get())
        }

    @Test
    fun destroyFailureDoesNotMaskSuccessfulBlock() =
        runTest {
            val process = FakeProcess(throwOnDestroy = true)
            val result = watchProcess(process) { "done" }
            assertEquals("done", result)
            assertTrue(process.destroys.get() >= 1)
        }
}
