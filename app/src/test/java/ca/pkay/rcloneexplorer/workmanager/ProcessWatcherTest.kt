package ca.pkay.rcloneexplorer.workmanager

import ca.pkay.rcloneexplorer.process.ProcessExecutor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ProcessWatcherTest {
    private open class FakeProcess(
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

    private class PidFieldProcess(
        @Suppress("unused") private val pid: Int,
    ) : FakeProcess()

    private class PidMethodProcess : FakeProcess() {
        @Suppress("FunctionOnlyReturningConstant", "unused")
        fun pid(): Long = 4242L
    }

    private class PidToStringProcess : FakeProcess() {
        override fun toString(): String = "Process[pid=5150, exitValue=0]"
    }

    private open class StubbornProcess : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val forceLatch = CountDownLatch(1)
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile
        private var exited = false

        @Volatile
        var destroyAtNanos: Long? = null

        @Volatile
        var forceAtNanos: Long? = null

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
            destroyAtNanos = System.nanoTime()
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            killBySignal()
            return this
        }

        fun killBySignal() {
            exited = true
            forceAtNanos = System.nanoTime()
            forceLatch.countDown()
        }
    }

    private class ExitingAfterDestroyProcess(
        private val exitDelayMillis: Long,
    ) : Process() {
        val destroys = AtomicInteger()
        val forceDestroys = AtomicInteger()
        val exitedLatch = CountDownLatch(1)
        private val destroyStarted = AtomicBoolean()
        private val input = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()

        @Volatile
        private var exited = false

        override fun getOutputStream(): OutputStream = output

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = input

        override fun waitFor(): Int {
            exitedLatch.await(2, TimeUnit.SECONDS)
            return if (exited) 0 else 143
        }

        override fun exitValue(): Int {
            if (exited) return 0
            throw IllegalThreadStateException()
        }

        override fun destroy() {
            destroys.incrementAndGet()
            if (!destroyStarted.compareAndSet(false, true)) return
            if (exitDelayMillis <= 0L) {
                markExited()
            } else {
                Thread(
                    {
                        Thread.sleep(exitDelayMillis)
                        markExited()
                    },
                    "fake-process-exit",
                ).start()
            }
        }

        override fun destroyForcibly(): Process {
            forceDestroys.incrementAndGet()
            markExited()
            return this
        }

        private fun markExited() {
            exited = true
            exitedLatch.countDown()
        }
    }

    @Test
    fun extractProcessPidReadsPublicPidMethod() {
        assertEquals(4242, extractProcessPid(PidMethodProcess()))
    }

    @Test
    fun extractProcessPidReadsPrivateField() {
        assertEquals(31337, extractProcessPid(PidFieldProcess(31337)))
    }

    @Test
    fun extractProcessPidFallsBackToString() {
        assertEquals(5150, extractProcessPid(PidToStringProcess()))
    }

    @Test
    fun extractProcessPidReturnsNullWhenUnavailable() {
        assertNull(extractProcessPid(FakeProcess()))
    }

    @Test
    fun extractProcessPidReadsDelegatedProcessFromStreamWrapper() {
        val fieldWrapped =
            ProcessExecutor { _, _ -> PidFieldProcess(31337) }
                .stream(arrayOf("fake"), emptyArray())
        val methodWrapped =
            ProcessExecutor { _, _ -> PidMethodProcess() }
                .stream(arrayOf("fake"), emptyArray())
        val toStringWrapped =
            ProcessExecutor { _, _ -> PidToStringProcess() }
                .stream(arrayOf("fake"), emptyArray())
        try {
            assertEquals(31337, extractProcessPid(fieldWrapped))
            assertEquals(4242, extractProcessPid(methodWrapped))
            assertEquals(5150, extractProcessPid(toStringWrapped))
        } finally {
            fieldWrapped.destroy()
            methodWrapped.destroy()
            toStringWrapped.destroy()
        }
    }

    @Test
    fun processForceKillerUsesSigkillBeforeFallbacks() {
        var killedPid: Int? = null
        var forced = false
        var destroyed = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321 },
                sigkillSender = { pid ->
                    killedPid = pid
                    true
                },
                destroyForciblyInvoker = {
                    forced = true
                    true
                },
                destroyInvoker = { destroyed = true },
                livenessChecker = { true },
            )

        assertTrue(killer.forceKill(FakeProcess()))
        assertEquals(4321, killedPid)
        assertFalse(forced)
        assertFalse(destroyed)
    }

    @Test
    fun processForceKillerFallsBackWhenPidUnavailable() {
        var signalCalls = 0
        var forced = false
        var destroyed = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { null },
                sigkillSender = {
                    signalCalls++
                    true
                },
                destroyForciblyInvoker = {
                    forced = true
                    true
                },
                destroyInvoker = { destroyed = true },
                livenessChecker = { true },
            )

        // Fallback destroyForcibly() may only send SIGTERM on Android, so the
        // killer must not claim SIGKILL was delivered.
        assertFalse(killer.forceKill(FakeProcess()))
        assertEquals(0, signalCalls)
        assertTrue(forced)
        assertFalse(destroyed)
    }

    @Test
    fun processForceKillerFallsBackWhenSigkillDeliveryFails() {
        var forced = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321 },
                sigkillSender = { false },
                destroyForciblyInvoker = {
                    forced = true
                    true
                },
                destroyInvoker = {},
                livenessChecker = { true },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertTrue(forced)
    }

    @Test
    fun processForceKillerDoesNotMaskDestroyForciblyFailure() {
        var destroyed = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { null },
                sigkillSender = { true },
                destroyForciblyInvoker = { error("unavailable") },
                destroyInvoker = { destroyed = true },
                livenessChecker = { true },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertTrue(destroyed)
    }

    @Test
    fun processForceKillerFallsBackToDestroyWhenDestroyForciblyUnavailable() {
        // Simulates API 23-25 where Process.destroyForcibly() does not exist.
        var destroyed = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { null },
                sigkillSender = { true },
                destroyForciblyInvoker = { false },
                destroyInvoker = { destroyed = true },
                livenessChecker = { true },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertTrue(destroyed)
    }

    @Test
    fun processForceKillerSkipsExitedProcess() {
        var signalCalls = 0
        var forced = false
        var destroyed = false
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321 },
                sigkillSender = {
                    signalCalls++
                    true
                },
                destroyForciblyInvoker = {
                    forced = true
                    true
                },
                destroyInvoker = { destroyed = true },
                livenessChecker = { false },
            )

        assertFalse(killer.forceKill(FakeProcess()))
        assertEquals(0, signalCalls)
        assertFalse(forced)
        assertFalse(destroyed)
    }

    @Test
    fun unresponsiveProcessIsForceDestroyedAfterGrace() {
        val process = StubbornProcess()
        process.destroyQuietly(graceMillis = 20)

        assertEquals(1, process.destroys.get())
        assertTrue(process.forceLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, process.destroyForciblyCalls())
    }

    @Test
    fun destroyQuietlyDoesNotForceBeforeGrace() {
        val process = StubbornProcess()
        var signalCalls = 0
        val killer =
            ProcessForceKiller(
                pidExtractor = { 4321 },
                sigkillSender = {
                    signalCalls++
                    process.killBySignal()
                    true
                },
                destroyForciblyInvoker = {
                    process.destroyForcibly()
                    true
                },
                destroyInvoker = {},
                livenessChecker = { true },
            )

        process.destroyQuietly(graceMillis = 100, forceKiller = killer)
        Thread.sleep(40)
        assertEquals(0, signalCalls)
        assertNull(process.forceAtNanos)
        assertTrue(process.forceLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, signalCalls)
        val destroyAt = process.destroyAtNanos
        val forceAt = process.forceAtNanos
        assertNotNull(destroyAt)
        assertNotNull(forceAt)
        assertTrue(forceAt!! - destroyAt!! >= TimeUnit.MILLISECONDS.toNanos(80))
    }

    @Test
    fun destroyQuietlyDoesNotEscalateWhenProcessExitsDuringGrace() {
        val process = ExitingAfterDestroyProcess(exitDelayMillis = 5)
        process.destroyQuietly(graceMillis = 30)

        assertTrue(process.exitedLatch.await(2, TimeUnit.SECONDS))
        Thread.sleep(150)
        assertEquals(1, process.destroys.get())
        assertEquals(0, process.forceDestroys.get())
    }

    @Test
    fun destroyQuietlySkipsEscalationWhenProcessExitedSynchronously() {
        val process = ExitingAfterDestroyProcess(exitDelayMillis = 0)
        process.destroyQuietly(graceMillis = 0)

        assertEquals(1, process.destroys.get())
        assertEquals(0, process.forceDestroys.get())
    }

    @Test
    fun destroyAndAwaitReturnsAfterGracefulExitWithoutForcing() =
        runBlocking {
            val process = ExitingAfterDestroyProcess(exitDelayMillis = 15)
            val exited = process.destroyAndAwaitQuietly(graceMillis = 1000, forceWaitMillis = 500)

            assertTrue(exited)
            assertEquals(0, process.exitValue())
            assertEquals(1, process.destroys.get())
            assertEquals(0, process.forceDestroys.get())
        }

    @Test
    fun destroyAndAwaitDoesNotForceBeforeGraceDeadline() =
        runBlocking {
            val process = StubbornProcess()
            var signalCalls = 0
            val killer =
                ProcessForceKiller(
                    pidExtractor = { 4321 },
                    sigkillSender = {
                        signalCalls++
                        process.killBySignal()
                        true
                    },
                    destroyForciblyInvoker = {
                        process.destroyForcibly()
                        true
                    },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )
            val job =
                launch(Dispatchers.Default) {
                    process.destroyAndAwaitQuietly(
                        graceMillis = 150,
                        forceWaitMillis = 500,
                        forceKiller = killer,
                    )
                }
            delay(50)
            assertNotNull(process.destroyAtNanos)
            assertEquals(0, signalCalls)
            assertNull(process.forceAtNanos)
            job.join()
            assertEquals(1, signalCalls)
            assertEquals(0, process.forceDestroys.get())
            val destroyAt = process.destroyAtNanos
            val forceAt = process.forceAtNanos
            assertNotNull(forceAt)
            assertTrue(forceAt!! - destroyAt!! >= TimeUnit.MILLISECONDS.toNanos(130))
        }

    @Test
    fun destroyAndAwaitEscalatesAfterGraceAndWaitsForExit() =
        runBlocking {
            val process = StubbornProcess()
            val exited = process.destroyAndAwaitQuietly(graceMillis = 30, forceWaitMillis = 500)

            assertTrue(exited)
            assertEquals(137, process.exitValue())
            assertEquals(1, process.destroys.get())
            assertEquals(1, process.forceDestroys.get())
            val destroyAt = process.destroyAtNanos
            val forceAt = process.forceAtNanos
            assertNotNull(destroyAt)
            assertNotNull(forceAt)
            assertTrue(forceAt!! - destroyAt!! >= TimeUnit.MILLISECONDS.toNanos(25))
        }

    @Test
    fun destroyAndAwaitStaysBoundedWhenForceKillCannotTerminateChild() =
        runBlocking {
            val process = StubbornProcess()
            val killer =
                ProcessForceKiller(
                    pidExtractor = { null },
                    sigkillSender = { true },
                    destroyForciblyInvoker = { false },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )
            val started = System.nanoTime()
            val exited =
                process.destroyAndAwaitQuietly(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    forceKiller = killer,
                )
            val elapsedNanos = System.nanoTime() - started
            assertFalse(exited)
            assertTrue(process.isProcessAlive())
            assertTrue(elapsedNanos >= TimeUnit.MILLISECONDS.toNanos(35))
            assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
            val error = runCatching { process.exitValue() }.exceptionOrNull()
            assertTrue(error is IllegalThreadStateException)
        }

    @Test
    fun destroyAndAwaitReportsResidualAliveUntilProcessActuallyExits() =
        runBlocking {
            val process = StubbornProcess()
            val killer =
                ProcessForceKiller(
                    pidExtractor = { null },
                    sigkillSender = { true },
                    destroyForciblyInvoker = { false },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )

            val firstExited =
                process.destroyAndAwaitQuietly(
                    graceMillis = 15,
                    forceWaitMillis = 25,
                    forceKiller = killer,
                )
            assertFalse(firstExited)
            assertTrue(process.isProcessAlive())

            process.killBySignal()
            val secondExited =
                process.destroyAndAwaitQuietly(
                    graceMillis = 15,
                    forceWaitMillis = 25,
                    forceKiller = killer,
                )
            assertTrue(secondExited)
            assertFalse(process.isProcessAlive())
        }

    @Test
    fun cancellingWatcherEscalatesAndWaitsForUnresponsiveProcessExit() =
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
            assertEquals(1, process.destroyForciblyCalls())
            assertEquals(137, process.exitValue())
        }

    @Test
    fun repeatedCancellationsEscalateAndDestroyUnresponsiveProcesses() =
        runBlocking {
            repeat(25) {
                val process = StubbornProcess()
                val entered = CompletableDeferred<Unit>()
                val job =
                    launch {
                        watchProcess(process, destroyGraceMillis = 5) {
                            entered.complete(Unit)
                            awaitCancellation()
                        }
                    }
                entered.await()
                job.cancelAndJoin()

                assertEquals(137, process.exitValue())
                assertEquals(1, process.destroyForciblyCalls())
            }
        }

    @Test
    fun destroyAndAwaitRespectsConfiguredGraceAndInjectedKillerForStreamingWrapper() =
        runBlocking {
            val process = StubbornProcess()
            val stream = ProcessExecutor { _, _ -> process }.stream(arrayOf("fake"), emptyArray())
            var signalCalls = 0
            val killer =
                ProcessForceKiller(
                    pidExtractor = { 4242 },
                    sigkillSender = {
                        signalCalls++
                        process.killBySignal()
                        true
                    },
                    destroyForciblyInvoker = {
                        process.destroyForcibly()
                        true
                    },
                    destroyInvoker = {},
                )
            val job =
                launch(Dispatchers.Default) {
                    stream.destroyAndAwaitQuietly(
                        graceMillis = 350,
                        forceWaitMillis = 500,
                        forceKiller = killer,
                    )
                }
            delay(250)
            assertNotNull(process.destroyAtNanos)
            assertEquals(0, signalCalls)
            assertNull(process.forceAtNanos)
            val exited = withTimeout(2_000) { job.join().let { true } }
            assertTrue(exited)
            assertEquals(1, signalCalls)
            assertEquals(0, process.forceDestroys.get())
            val destroyAt = process.destroyAtNanos
            val forceAt = process.forceAtNanos
            assertNotNull(destroyAt)
            assertNotNull(forceAt)
            assertTrue(forceAt!! - destroyAt!! >= TimeUnit.MILLISECONDS.toNanos(300))
            assertFalse(stream.diagnosticReaderAlive())
        }

    @Test
    fun destroyQuietlyEscalationExecutorIsDaemon() {
        val process = StubbornProcess()
        process.destroyQuietly(graceMillis = 5)
        assertTrue(process.forceLatch.await(2, TimeUnit.SECONDS))

        val destroyThread =
            Thread.getAllStackTraces().keys.firstOrNull { it.name == "rclone-process-destroy" }
        assertNotNull(destroyThread)
        assertTrue(destroyThread!!.isDaemon)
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
    fun cancellingWatcherReportsCleanupExitWhenProcessExits() =
        runBlocking {
            val process = FakeProcess()
            val entered = CompletableDeferred<Unit>()
            var cleanupResult: Boolean? = null
            val job =
                launch {
                    watchProcess(
                        process,
                        onCleanupResult = { cleanupResult = it },
                    ) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            entered.await()
            job.cancelAndJoin()
            assertEquals(1, process.destroys.get())
            assertEquals(true, cleanupResult)
        }

    @Test
    fun cancellingWatcherReportsResidualAliveAndStaysBounded() =
        runBlocking {
            val process = StubbornProcess()
            val killer =
                ProcessForceKiller(
                    pidExtractor = { null },
                    sigkillSender = { true },
                    destroyForciblyInvoker = { false },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )
            val entered = CompletableDeferred<Unit>()
            var cleanupResult: Boolean? = null
            val started = System.nanoTime()
            val job =
                launch {
                    watchProcess(
                        process,
                        destroyGraceMillis = 20,
                        forceKiller = killer,
                        forceWaitMillis = 30,
                        onCleanupResult = { cleanupResult = it },
                    ) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }
            entered.await()
            job.cancelAndJoin()
            val elapsedNanos = System.nanoTime() - started

            assertEquals(false, cleanupResult)
            assertTrue(process.isProcessAlive())
            assertTrue(elapsedNanos >= TimeUnit.MILLISECONDS.toNanos(35))
            assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
        }

    @Test
    fun destroyAndAwaitClosesBlockedReaderWhenChildSurvives() =
        runBlocking {
            val process = ControlledNativeProcess(blockErrorStream = true)
            val killer =
                ProcessForceKiller(
                    pidExtractor = { null },
                    sigkillSender = { true },
                    destroyForciblyInvoker = { false },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )
            val read =
                async(Dispatchers.IO) {
                    process.errorStream.read()
                }
            assertTrue(process.errorReadStarted.await(2, TimeUnit.SECONDS))

            val exited =
                process.destroyAndAwaitQuietly(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    forceKiller = killer,
                )

            assertFalse(exited)
            assertTrue(process.isProcessAlive())
            assertTrue(process.streamClosed.await(1, TimeUnit.SECONDS))
            assertEquals(-1, withTimeout(1_000) { read.await() })
            process.markExited()
        }

    @Test
    fun cancellingWatcherStaysBoundedWhenAwaitExitCodeBlocksOnSurvivingChild() =
        runBlocking {
            val process = ControlledNativeProcess()
            val killer =
                ProcessForceKiller(
                    pidExtractor = { null },
                    sigkillSender = { true },
                    destroyForciblyInvoker = { false },
                    destroyInvoker = {},
                    livenessChecker = { true },
                )
            val entered = CompletableDeferred<Unit>()
            var cleanupResult: Boolean? = null
            val job =
                launch {
                    watchProcess(
                        process,
                        destroyGraceMillis = 20,
                        forceKiller = killer,
                        forceWaitMillis = 30,
                        onCleanupResult = { cleanupResult = it },
                    ) {
                        entered.complete(Unit)
                        process.awaitExitCode()
                    }
                }
            entered.await()
            val started = System.nanoTime()
            withTimeout(3_000) { job.cancelAndJoin() }
            val elapsedNanos = System.nanoTime() - started

            assertEquals(false, cleanupResult)
            assertTrue(process.isProcessAlive())
            assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
            process.markExited()
        }

    @Test
    fun awaitExitCodePreservesSuccessWhenCancellationArrivesAfterChildExited() =
        runBlocking {
            val jobRef = AtomicReference<Job?>(null)
            val process =
                object : Process() {
                    private val input = ByteArrayInputStream(ByteArray(0))
                    private val output = ByteArrayOutputStream()

                    override fun getOutputStream(): OutputStream = output

                    override fun getInputStream(): InputStream = input

                    override fun getErrorStream(): InputStream = input

                    override fun waitFor(): Int = 0

                    override fun exitValue(): Int {
                        jobRef.get()?.cancel()
                        return 0
                    }

                    override fun destroy() = Unit
                }
            var exitCode: Int? = null
            val job =
                launch(start = CoroutineStart.LAZY) {
                    exitCode = process.awaitExitCode()
                }
            jobRef.set(job)
            job.start()
            job.join()

            assertEquals(0, exitCode)
        }

    @Test
    fun destroyFailureDoesNotMaskSuccessfulBlock() =
        runTest {
            val process = FakeProcess(throwOnDestroy = true)
            val result = watchProcess(process) { "done" }
            assertEquals("done", result)
            assertTrue(process.destroys.get() >= 1)
        }

    private fun StubbornProcess.destroyForciblyCalls(): Int = forceDestroys.get()
}
