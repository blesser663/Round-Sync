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
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProcessExecutorTest {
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
