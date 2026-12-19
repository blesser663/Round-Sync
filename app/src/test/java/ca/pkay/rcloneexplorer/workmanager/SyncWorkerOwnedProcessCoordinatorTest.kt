package ca.pkay.rcloneexplorer.workmanager

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerOwnedProcessCoordinatorTest {
    private fun registry() =
        ProcessOwnershipRegistry(
            graceMillis = 10,
            forceWaitMillis = 15,
            monitorIntervalMillis = 5,
        )

    @Test
    fun launchChecksGenerationAndInvokesSpawnOutsideGate() =
        runBlocking {
            val registry = registry()
            var current = true
            val coordinator = OwnedProcessCoordinator({ registry }, { current })
            val process = ControlledNativeProcess(initiallyExited = true, exitCode = 0)
            var prepares = 0
            var spawns = 0
            var stale = 0

            val result =
                coordinator.launch(onStaleConfiguration = { stale++ }) {
                    prepares++
                    {
                        spawns++
                        process
                    }
                }

            assertTrue(result is OwnedProcessCoordinator.LaunchResult.Spawned)
            assertSame(
                process,
                (result as OwnedProcessCoordinator.LaunchResult.Spawned).process,
            )
            assertEquals(1, prepares)
            assertEquals(1, spawns)
            assertEquals(0, stale)
            assertFalse(coordinator.hasRetainedProcessReference)

            current = false
            val skipped =
                coordinator.launch(onStaleConfiguration = { stale++ }) {
                    prepares++
                    { error("spawn must not be invoked") }
                }
            assertSame(OwnedProcessCoordinator.LaunchResult.Skipped, skipped)
            assertEquals(1, prepares)
            assertEquals(1, stale)
        }

    @Test
    fun launchReportsSpawnedNullWhenRcloneDidNotStart() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val result = coordinator.launch(onStaleConfiguration = {}) { { null } }
            assertEquals(
                OwnedProcessCoordinator.LaunchResult.Spawned(null),
                result,
            )
        }

    @Test
    fun attachFailureDestroysProcessAndRecordsCleanup() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val process = ControlledNativeProcess(exitOnDestroyCall = 1)
            try {
                val lease = requireNotNull(registry.acquire("task"))
                lease.releaseIfUnused()
                val result = coordinator.attach(process, lease)
                assertFalse(result.attached)
                assertTrue(result.cleanupExited)
                assertFalse(process.isProcessAlive())
                assertTrue(lease.cleanupResult == true)
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun watchRunsBlockAndRecordsCleanupResult() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val process = ControlledNativeProcess(initiallyExited = true, exitCode = 0)
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(coordinator.attach(process, lease).attached)
                val value = coordinator.watch(process, lease) { "completed" }
                assertEquals("completed", value)
                assertTrue(lease.cleanupResult == true)
                assertEquals(0, registry.activeKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun settleRetainsUnresolvedChildAndClearsAfterExit() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val process = ControlledNativeProcess()
            try {
                val lease = requireNotNull(registry.acquire("task"))
                assertTrue(coordinator.attach(process, lease).attached)
                coordinator.retain(process)
                assertTrue(coordinator.hasRetainedProcessReference)

                assertTrue(coordinator.settle(lease))
                assertTrue(coordinator.hasRetainedProcessReference)
                assertSame(process, coordinator.retainedProcessOrNull)
                assertEquals(1, registry.unresolvedKeyCount())

                process.markExited(0)
                assertFalse(coordinator.settle(lease))
                assertFalse(coordinator.hasRetainedProcessReference)
                assertNull(coordinator.retainedProcessOrNull)
                assertEquals(0, registry.unresolvedKeyCount())
            } finally {
                process.markExited(0)
                registry.clearForTests()
            }
        }

    @Test
    fun settleWithoutRetainedProcessReleasesUnusedLease() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val lease = requireNotNull(registry.acquire("task"))
            assertFalse(coordinator.settle(lease))
            assertEquals(0, registry.activeKeyCount())
            assertFalse(coordinator.hasRetainedProcessReference)
        }

    @Test
    fun clearRetainedHonorsObservedCleanupExit() =
        runBlocking {
            val registry = registry()
            val coordinator = OwnedProcessCoordinator({ registry }, { true })
            val process = ControlledNativeProcess()
            coordinator.retain(process)
            coordinator.clearRetainedIfGone(process, cleanupExited = true)
            assertFalse(coordinator.hasRetainedProcessReference)
            assertEquals(0, registry.activeKeyCount())
        }
}
