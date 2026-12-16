package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class WorkPolicyTest {
    @Test
    fun syncTagsTargetTaskAndWorkerClass() {
        assertEquals(
            listOf("42", SyncWorker::class.java.name),
            SyncWorkPolicy.tagsFor(42L),
        )
    }

    @Test
    fun ephemeralTagsAreUniqueStableAndIncludeWorkerClass() {
        val first = EphemeralWorkPolicy.newTransferTag()
        val second = EphemeralWorkPolicy.newTransferTag()
        assertTrue(first.isNotBlank())
        assertNotEquals(first, second)
        assertEquals(
            listOf(first, EphemeralWorker::class.java.name),
            EphemeralWorkPolicy.tagsFor(first),
        )
    }

    @Test
    fun failedTaskRunDoesNotPreventQueuedRunFromExecuting() =
        runBlocking {
            val executionOrder = mutableListOf<String>()
            val first =
                async {
                    runCatching {
                        SyncExecutionGate.withTaskLock(7L) {
                            executionOrder += "first"
                            yield()
                            error("failed run")
                        }
                    }
                }
            val second =
                async {
                    SyncExecutionGate.withTaskLock(7L) {
                        executionOrder += "second"
                    }
                }
            first.await()
            second.await()
            assertEquals(listOf("first", "second"), executionOrder)
        }

    @Test
    fun unresolvedProcessBlocksNextRunAfterTaskLockReleases() =
        runBlocking {
            val registry =
                ProcessOwnershipRegistry(
                    graceMillis = 20,
                    forceWaitMillis = 30,
                    monitorIntervalMillis = 5,
                )
            val key = SyncWorker.syncOwnershipKey(88L)
            val process = ControlledNativeProcess()
            try {
                SyncExecutionGate.withTaskLock(88L) {
                    val lease = requireNotNull(registry.acquire(key))
                    assertTrue(lease.attach(process))
                    lease.recordCleanup(false)
                }
                assertEquals(0, SyncExecutionGate.activeLockCount())
                assertEquals(1, registry.unresolvedKeyCount())

                val started = System.nanoTime()
                assertNull(
                    SyncExecutionGate.withTaskLock(88L) {
                        registry.acquire(key)
                    },
                )
                val elapsedNanos = System.nanoTime() - started
                assertTrue(elapsedNanos < TimeUnit.SECONDS.toNanos(2))
                assertEquals(1, registry.unresolvedKeyCount())

                process.markExited(0)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (registry.isTracked(key) && System.nanoTime() < deadline) {
                    delay(5)
                }
                assertTrue(!registry.isTracked(key))
                val recovered =
                    SyncExecutionGate.withTaskLock(88L) {
                        registry.acquire(key)
                    }
                assertTrue(recovered != null)
                recovered!!.releaseIfUnused()
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun idleTaskLocksAreRemovedAfterSuccessAndFailure() =
        runBlocking {
            assertEquals(0, SyncExecutionGate.activeLockCount())
            SyncExecutionGate.withTaskLock(9001L) { }
            runCatching {
                SyncExecutionGate.withTaskLock(9002L) {
                    error("failed run")
                }
            }
            assertEquals(0, SyncExecutionGate.activeLockCount())
        }

    @Test
    fun sameTaskRunsAreSerializedWithoutBlockingOtherTasks() =
        runBlocking {
            val events = mutableListOf<String>()
            val first =
                async {
                    SyncExecutionGate.withTaskLock(1L) {
                        events += "a1-start"
                        yield()
                        events += "a1-end"
                    }
                }
            val sameTask =
                async {
                    SyncExecutionGate.withTaskLock(1L) {
                        events += "a2-start"
                        yield()
                        events += "a2-end"
                    }
                }
            val otherTask =
                async {
                    SyncExecutionGate.withTaskLock(2L) {
                        events += "b-start"
                        events += "b-end"
                    }
                }
            listOf(first, sameTask, otherTask).awaitAll()
            assertEquals("a1-start", events.first())
            assertTrue(events.indexOf("a1-end") < events.indexOf("a2-start"))
            assertTrue(events.indexOf("b-start") < events.indexOf("a2-end"))
        }
}
