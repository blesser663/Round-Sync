package ca.pkay.rcloneexplorer.services

import android.content.Context
import android.content.Intent
import android.util.SparseArray
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.process.ProcessExecutor
import ca.pkay.rcloneexplorer.rcd.RcdProcessCleanup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class RcdServiceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeProcess : Process() {
        val destroys = AtomicInteger()
        private val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile private var exitCode: Int? = null

        private fun exit(code: Int) {
            exitCode = code
            exited.countDown()
        }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return exitCode ?: 0
        }

        override fun exitValue(): Int = exitCode ?: throw IllegalThreadStateException()

        override fun destroy() {
            destroys.incrementAndGet()
            if (exitCode == null) exit(0)
        }
    }

    private class DestroyIgnoringProcess : Process() {
        val destroys = AtomicInteger()
        val destroyEntered = CountDownLatch(1)
        private val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile private var allowExit = false

        fun release() {
            allowExit = true
            exited.countDown()
        }

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return 0
        }

        override fun exitValue(): Int {
            if (!allowExit) throw IllegalThreadStateException()
            return 0
        }

        override fun destroy() {
            destroys.incrementAndGet()
            destroyEntered.countDown()
        }

        override fun destroyForcibly(): Process = this
    }

    private class ExitOnDestroyProcess(
        private val exitOnDestroy: Int,
    ) : Process() {
        val destroys = AtomicInteger()
        val exited = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile private var exitCode: Int? = null

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exited.await()
            return exitCode ?: 0
        }

        override fun exitValue(): Int = exitCode ?: throw IllegalThreadStateException()

        override fun destroy() {
            if (destroys.incrementAndGet() >= exitOnDestroy && exitCode == null) {
                exitCode = 0
                exited.countDown()
            }
        }

        override fun destroyForcibly(): Process = this
    }

    private class ControlledExecutor(
        private val failure: Throwable? = null,
    ) : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            failure?.let { throw it }
            synchronized(this) { tasks.addLast(command) }
        }

        fun runNext(): Boolean {
            val task = synchronized(this) { tasks.removeFirstOrNull() } ?: return false
            task.run()
            return true
        }

        fun hasQueuedTask(): Boolean = synchronized(this) { tasks.isNotEmpty() }
    }

    @Test
    fun waitOnlineReturnsFalseWithoutThrowingWhenNoRcdWasStarted() {
        val service = Robolectric.buildService(RcdService::class.java).create().get()
        assertFalse(service.waitOnline(0))
    }

    @Test
    fun lateJobsUpdateDoesNotReviveShutdownService() {
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        controller.destroy()
        assertTrue(service.isShutdown())

        service.onRcdJobsUpdate(SparseArray<RcloneRcd.JobStatusResponse>())

        assertTrue(service.isShutdown())
    }

    @Test
    fun failedStartIsNotCachedAndRetryOwnsStartedProcess() {
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        val created = ArrayList<RcloneRcd>()
        val process = FakeProcess()
        val failSpawn = AtomicReference(true)
        service.rcdFactory = { context, handler ->
            val executor =
                ProcessExecutor { _, _ ->
                    if (failSpawn.getAndSet(false)) throw IOException("spawn failed")
                    process
                }
            RcloneRcd(context, handler, executor) { 45678 }.also { created.add(it) }
        }
        try {
            val failure = runCatching { service.getLocalRcd() }.exceptionOrNull()
            assertTrue(failure is RuntimeException)
            val field = RcdService::class.java.getDeclaredField("rcloneRcd")
            field.isAccessible = true
            assertNull(field.get(service))

            val rcd = service.getLocalRcd()
            assertSame(created[1], rcd)
            assertTrue(rcd.isAlive())
            assertEquals(2, created.size)

            controller.destroy()
            assertEquals(1, process.destroys.get())
            assertTrue(service.isShutdown())
            assertThrows(IllegalStateException::class.java) { service.getLocalRcd() }
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun serviceShutdownRestartAbortsSpawnWhileRetainedProcessStillAlive() {
        val stuck = DestroyIgnoringProcess()
        val replacement = FakeProcess()
        val processes = ArrayDeque(listOf(stuck, replacement))
        val spawns = AtomicInteger()
        val executor =
            ProcessExecutor { _, _ ->
                spawns.incrementAndGet()
                processes.removeFirst()
            }
        val cleanupExecutor = ControlledExecutor()
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 5,
                pollIntervalMillis = 1,
                executor = cleanupExecutor,
            )
        val factory: (Context, RcloneRcd.JobsUpdateHandler?) -> RcloneRcd = { context, handler ->
            RcloneRcd(context, handler, executor, cleanup) { 45678 }
        }
        val firstController = Robolectric.buildService(RcdService::class.java).create()
        val firstService = firstController.get()
        firstService.rcdFactory = factory
        try {
            assertTrue(firstService.getLocalRcd().isAlive())
            assertEquals(1, spawns.get())

            firstController.destroy()

            assertTrue(firstService.isShutdown())
            assertEquals(1, stuck.destroys.get())
            assertTrue(cleanup.hasPending())
            assertTrue(cleanupExecutor.runNext())
            assertEquals(3, stuck.destroys.get())
            assertEquals(1, spawns.get())

            val secondController = Robolectric.buildService(RcdService::class.java).create()
            try {
                val secondService = secondController.get()
                secondService.rcdFactory = factory

                val failure = runCatching { secondService.getLocalRcd() }.exceptionOrNull()

                assertTrue(failure is IllegalStateException)
                assertEquals(1, spawns.get())
                assertEquals(6, stuck.destroys.get())

                stuck.release()
                assertTrue(secondService.getLocalRcd().isAlive())
                assertEquals(2, spawns.get())
                assertEquals(7, stuck.destroys.get())
            } finally {
                secondController.destroy()
            }
            assertEquals(1, replacement.destroys.get())
        } finally {
            stuck.release()
            firstController.destroy()
            cleanup.retryPending()
        }
    }

    @Test
    fun shutdownReturnsBeforeBackgroundCleanupRetriesAndClearsPendingOnExit() {
        val cleanupExecutor = ControlledExecutor()
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 50,
                pollIntervalMillis = 1,
                executor = cleanupExecutor,
            )
        val process = ExitOnDestroyProcess(exitOnDestroy = 2)
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        service.rcdFactory = { context, handler ->
            RcloneRcd(context, handler, ProcessExecutor { _, _ -> process }, cleanup) { 45678 }
        }
        try {
            assertTrue(service.getLocalRcd().isAlive())
            controller.destroy()

            assertTrue(service.isShutdown())
            assertEquals(1, process.destroys.get())
            assertTrue(cleanup.hasPending())
            assertTrue(cleanupExecutor.hasQueuedTask())

            assertTrue(cleanupExecutor.runNext())
            assertEquals(2, process.destroys.get())
            assertFalse(cleanup.hasPending())
            assertEquals(0L, process.exited.count)
        } finally {
            controller.destroy()
            cleanup.retryPending()
        }
    }

    @Test
    fun rejectedAsyncCleanupSchedulingReleasesOwnershipAndRetainsPending() {
        assertAsyncCleanupSchedulingFailureRetainsPending(
            java.util.concurrent.RejectedExecutionException("rejected"),
        )
    }

    @Test
    fun runtimeFailureAsyncCleanupSchedulingReleasesOwnershipAndRetainsPending() {
        assertAsyncCleanupSchedulingFailureRetainsPending(RuntimeException("executor failed"))
    }

    private fun assertAsyncCleanupSchedulingFailureRetainsPending(failure: Throwable) {
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 5,
                pollIntervalMillis = 1,
                executor = ControlledExecutor(failure),
            )
        val process = DestroyIgnoringProcess()
        try {
            cleanup.destroyWithRetryAsync(process)

            assertEquals(1, process.destroys.get())
            assertTrue(cleanup.hasPending())

            process.release()
            assertTrue(cleanup.retryPending())
            assertEquals(2, process.destroys.get())
            assertFalse(cleanup.hasPending())
        } finally {
            process.release()
            cleanup.retryPending()
        }
    }

    @Test
    fun inlineAsyncCleanupExecutorCompletesOwnershipOnce() {
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 5,
                pollIntervalMillis = 1,
                executor = Executor { it.run() },
            )
        val process = ExitOnDestroyProcess(exitOnDestroy = 2)
        try {
            cleanup.destroyWithRetryAsync(process)

            assertEquals(2, process.destroys.get())
            assertFalse(cleanup.hasPending())
            assertEquals(0L, process.exited.count)
        } finally {
            cleanup.retryPending()
        }
    }

    @Test
    fun startRcdSucceedsWhenAsyncCleanupProcessExitedBeforeQueuedTaskRuns() {
        val cleanupExecutor = ControlledExecutor()
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 50,
                pollIntervalMillis = 1,
                executor = cleanupExecutor,
            )
        val first = DestroyIgnoringProcess()
        val replacement = FakeProcess()
        val processes = ArrayDeque(listOf(first, replacement))
        val spawns = AtomicInteger()
        val rcd =
            RcloneRcd(
                context,
                null,
                ProcessExecutor { _, _ ->
                    spawns.incrementAndGet()
                    processes.removeFirst()
                },
                cleanup,
            ) { 45678 }
        try {
            rcd.startRcd()
            assertTrue(rcd.isAlive())

            rcd.stopRcdAsync()
            assertEquals(1, first.destroys.get())
            assertTrue(cleanup.hasPending())
            assertTrue(cleanupExecutor.hasQueuedTask())

            first.release()
            rcd.startRcd()

            assertEquals(2, spawns.get())
            assertTrue(rcd.isAlive())
            assertTrue(cleanupExecutor.runNext())
            assertEquals(1, first.destroys.get())
            assertFalse(cleanup.hasPending())
        } finally {
            first.release()
            rcd.stopRcd()
            cleanup.retryPending()
        }
    }

    @Test
    fun destroyIsBoundedAndDoesNotHoldServiceMonitorDuringCleanupRetries() {
        val cleanupExecutor = ControlledExecutor()
        val cleanup =
            RcdProcessCleanup(
                attemptGraceMillis = 200,
                pollIntervalMillis = 5,
                executor = cleanupExecutor,
            )
        val process = DestroyIgnoringProcess()
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        service.rcdFactory = { context, handler ->
            RcloneRcd(context, handler, ProcessExecutor { _, _ -> process }, cleanup) { 45678 }
        }
        assertTrue(service.getLocalRcd().isAlive())
        val monitorAcquiredDuringRetries = AtomicBoolean(false)
        val observer =
            Thread {
                check(process.destroyEntered.await(5, TimeUnit.SECONDS))
                val probeDone = CountDownLatch(1)
                val probe =
                    Thread {
                        synchronized(service) { }
                        probeDone.countDown()
                    }.apply {
                        isDaemon = true
                        start()
                    }
                if (probeDone.await(120, TimeUnit.MILLISECONDS)) {
                    monitorAcquiredDuringRetries.set(true)
                }
                probe.join(2_000)
            }.apply {
                isDaemon = true
                start()
            }
        var elapsedMillis = 0L
        try {
            val startNanos = System.nanoTime()
            controller.destroy()
            elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            observer.join(2_000)
            assertTrue("controller.destroy exceeded bound: ${elapsedMillis}ms", elapsedMillis < 1_000)
            assertTrue("cleanup retried while holding the service monitor", monitorAcquiredDuringRetries.get())
            assertEquals(1, process.destroys.get())
            assertTrue(cleanup.hasPending())
            assertTrue(cleanupExecutor.hasQueuedTask())
            assertTrue(cleanupExecutor.runNext())
            assertEquals(3, process.destroys.get())
            assertTrue(cleanup.hasPending())
        } finally {
            process.release()
            cleanup.retryPending()
        }
    }

    @Test
    fun stopForegroundActionShutsDownAndNextStartResumesService() {
        val controller = Robolectric.buildService(RcdService::class.java).create()
        val service = controller.get()
        val first = FakeProcess()
        val second = FakeProcess()
        val processes = ArrayDeque(listOf(first, second))
        service.rcdFactory = { context, handler ->
            RcloneRcd(context, handler, ProcessExecutor { _, _ -> processes.removeFirst() }) { 45678 }
        }
        try {
            assertTrue(service.getLocalRcd().isAlive())
            service.onStartCommand(
                Intent(service, RcdService::class.java).setAction(RcdService.ACTION_STOP_FOREGROUND),
                0,
                2,
            )
            assertTrue(service.isShutdown())
            assertEquals(1, first.destroys.get())

            service.onStartCommand(Intent(service, RcdService::class.java), 0, 3)
            assertFalse(service.isShutdown())
            assertTrue(service.getLocalRcd().isAlive())
            assertEquals(0, second.destroys.get())
        } finally {
            controller.destroy()
        }
        assertEquals(1, second.destroys.get())
    }
}
