package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

class ProcessOwnershipTest {
    private fun registry() =
        ProcessOwnershipRegistry(
            graceMillis = 20,
            forceWaitMillis = 30,
            monitorIntervalMillis = 5,
        )

    @Test
    fun residualProcessStaysTrackedBlocksConflictAndRecoversAfterExit() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                lease.recordCleanup(false)
                assertEquals(false, lease.cleanupResult)
                assertEquals(1, registry.unresolvedKeyCount())

                var resolvedCallbacks = 0
                lease.onResolved { resolvedCallbacks++ }
                assertEquals(0, resolvedCallbacks)

                val started = System.nanoTime()
                assertNull(registry.acquire("task"))
                val elapsedNanos = System.nanoTime() - started
                assertTrue(process.destroyCalls.get() >= 1)
                assertTrue(elapsedNanos >= TimeUnit.MILLISECONDS.toNanos(30))
                assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertEquals(1, registry.unresolvedKeyCount())

                process.markExited(0)
                awaitCondition { !registry.isTracked("task") }
                assertEquals(1, resolvedCallbacks)
                assertEquals(0, registry.unresolvedKeyCount())

                val recovered = requireNotNull(registry.acquire("task"))
                assertTrue(recovered !== lease)
                recovered.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun normalExitedCleanupReleasesOwnershipForNextRun() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                process.markExited(0)
                lease.recordCleanup(true)

                assertEquals(true, lease.cleanupResult)
                assertEquals(0, registry.activeKeyCount())
                assertEquals(0, registry.unresolvedKeyCount())

                val next = requireNotNull(registry.acquire("task"))
                next.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun activeProcessConflictIsRefusedWithoutDestroyingTheRunner() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))

                val started = System.nanoTime()
                assertNull(registry.acquire("task"))
                val elapsedNanos = System.nanoTime() - started

                assertTrue(elapsedNanos < TimeUnit.MILLISECONDS.toNanos(200))
                assertEquals(0, process.destroyCalls.get())
                assertTrue(process.isProcessAlive())
                assertEquals(1, registry.activeKeyCount())

                process.markExited(0)
                lease.recordCleanup(true)
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun finallyExitingChildIsRetiredDuringNextAcquireAndAllowsNewRun() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess(exitOnDestroyCall = 2)
            try {
                val firstLease = requireNotNull(registry.acquire("task"))
                assertTrue(firstLease.attach(process))
                val firstExited = registry.destroyAndAwait(process)
                assertFalse(firstExited)
                firstLease.recordCleanup(firstExited)
                assertEquals(false, firstLease.cleanupResult)
                assertEquals(1, registry.unresolvedKeyCount())

                var callbacks = 0
                firstLease.onResolved { callbacks++ }

                val nextLease = requireNotNull(registry.acquire("task"))
                assertTrue(nextLease !== firstLease)
                assertEquals(2, process.destroyCalls.get())
                assertFalse(process.isProcessAlive())
                assertEquals(1, callbacks)
                assertEquals(0, registry.unresolvedKeyCount())

                nextLease.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun settleProcessReconcilesResidualWithoutRepeatingTimeout() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                lease.recordCleanup(false)
                val destroysBefore = process.destroyCalls.get()

                val started = System.nanoTime()
                assertTrue(registry.settleProcess(process, lease))
                val elapsedNanos = System.nanoTime() - started
                assertTrue(elapsedNanos < TimeUnit.MILLISECONDS.toNanos(200))
                assertEquals(destroysBefore, process.destroyCalls.get())

                process.markExited(0)
                assertFalse(registry.settleProcess(process, lease))
                assertEquals(0, registry.unresolvedKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun unresolvedCallbackRunsOnceWhenProcessExitsAfterMonitorRetirement() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                lease.recordCleanup(false)
                var callbacks = 0
                lease.onResolved { callbacks++ }
                process.markExited(0)
                awaitCondition { !registry.isTracked("task") }
                awaitCondition { callbacks == 1 }
                lease.recordCleanup(false)
                assertEquals(1, callbacks)
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun monitorSchedulingFailureFallsBackToPollingThread() =
        runBlocking {
            val rejectingExecutor =
                object : ScheduledThreadPoolExecutor(1) {
                    override fun scheduleWithFixedDelay(
                        command: Runnable,
                        initialDelay: Long,
                        delay: Long,
                        unit: TimeUnit,
                    ): ScheduledFuture<*> = throw RejectedExecutionException("monitor unavailable")
                }
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                    monitorExecutor = rejectingExecutor,
                )
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                lease.recordCleanup(false)
                assertEquals(1, registry.unresolvedKeyCount())

                process.markExited(0)
                awaitCondition { !registry.isTracked("task") }
                assertEquals(0, registry.unresolvedKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
                rejectingExecutor.shutdownNow()
            }
        }

    @Test
    fun attachFailureCleanupKeepsLiveProcessTrackedAndRecovers() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                // Force the reservation to be stale before attach so the attach fails.
                registry.clearForTests()
                assertFalse(lease.attach(process))

                val exited = registry.destroyAndAwait(process)
                assertFalse(exited)
                lease.recordCleanup(exited)

                assertEquals(false, lease.cleanupResult)
                assertEquals(1, registry.unresolvedKeyCount())
                assertTrue(registry.isTracked("task"))
                assertNull(registry.acquire("task"))

                process.markExited(0)
                awaitCondition { !registry.isTracked("task") }
                val next = requireNotNull(registry.acquire("task"))
                next.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun resolvedCallbackExceptionDoesNotPreventOtherCallbacks() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(lease.attach(process))
                lease.recordCleanup(false)

                var secondCallbackCalls = 0
                lease.onResolved { error("deferred cleanup failed") }
                lease.onResolved { secondCallbackCalls++ }

                process.markExited(0)
                awaitCondition { !registry.isTracked("task") }
                awaitCondition { secondCallbackCalls == 1 }
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun quiesceDestroysActiveProcessesBlocksNewLeasesAndSpawnsAndResumesAfterEnd() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess(exitOnDestroyCall = 1)
            val pendingLease = requireNotNull(registry.acquire("pending"))
            try {
                val activeLease = requireNotNull(registry.acquire("active"))
                assertTrue(activeLease.beginSpawn())
                assertTrue(activeLease.attach(process))

                assertTrue(registry.beginQuiesce(timeoutMillis = 500))
                assertFalse(process.isProcessAlive())
                assertTrue(process.destroyCalls.get() >= 1)
                assertNull(registry.acquire("new"))
                assertFalse(pendingLease.beginSpawn())

                registry.endQuiesce()
                val resumed = requireNotNull(registry.acquire("new"))
                resumed.releaseIfUnused()
                activeLease.recordCleanup(true)
                pendingLease.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                pendingLease.releaseIfUnused()
                registry.endQuiesce()
                registry.clearForTests()
            }
        }

    @Test
    fun quiesceWaitsForInFlightSpawnToAttachThenDestroysTheProcess() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess(exitOnDestroyCall = 1)
            val lease = requireNotNull(registry.acquire("spawning"))
            assertTrue(lease.beginSpawn())
            try {
                var quiesced = false
                val quiesceJob =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        quiesced = registry.beginQuiesce(timeoutMillis = 500)
                    }
                assertTrue(lease.attach(process))
                quiesceJob.join()

                assertTrue(quiesced)
                assertFalse(process.isProcessAlive())
                assertTrue(process.destroyCalls.get() >= 1)
                lease.recordCleanup(true)
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.endQuiesce()
                registry.clearForTests()
            }
        }

    @Test
    fun quiesceTimesOutBoundedWhenProcessSurvivesAndReleasesGate() =
        runBlocking {
            val registry = registry()
            val process = ControlledNativeProcess()
            val lease = requireNotNull(registry.acquire("stubborn"))
            assertTrue(lease.attach(process))
            try {
                val started = System.nanoTime()
                assertFalse(registry.beginQuiesce(timeoutMillis = 80))
                val elapsedNanos = System.nanoTime() - started

                assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertTrue(process.destroyCalls.get() >= 1)
                assertTrue(process.isProcessAlive())
                val other = requireNotNull(registry.acquire("other"))
                other.releaseIfUnused()
            } finally {
                process.markExited(0)
                lease.recordCleanup(true)
                registry.clearForTests()
            }
        }

    private suspend fun awaitCondition(
        timeoutMillis: Long = 2_000,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!condition()) {
            if (System.nanoTime() >= deadline) {
                throw AssertionError("Condition was not met within $timeoutMillis ms")
            }
            kotlinx.coroutines.delay(5)
        }
    }
}
