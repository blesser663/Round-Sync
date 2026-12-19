package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.RemoteFolderPickerThumbnailParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFolderPickerThumbnailCoordinatorTest {
    private data class StartedServe(
        val remote: RemoteItem,
        val auth: String?,
        val port: Int,
    )

    private class ManualInitLauncher {
        val blocks = ArrayDeque<suspend () -> Unit>()

        fun launch(block: suspend () -> Unit): Job =
            Job().also {
                blocks.addLast(block)
            }

        fun runNext() {
            val block = blocks.removeFirst()
            runBlocking { block() }
        }
    }

    private class Harness(
        val remote: RemoteItem = RemoteItem("drive", "drive"),
        private val createParams: suspend () -> RemoteFolderPickerThumbnailParams = {
            RemoteFolderPickerThumbnailParams("auth-token", 29180)
        },
        private val launchOverride: ((suspend () -> Unit) -> Job)? = null,
    ) {
        var contextAvailable = true
        var isAdded = true
        var isStarted = true
        var stopCount = 0
        val launcher = ManualInitLauncher()
        val started = mutableListOf<StartedServe>()
        val displayUpdates = mutableListOf<Pair<SettingsSnapshot, Boolean>>()
        val errors = mutableListOf<String>()

        val coordinator =
            RemoteFolderPickerThumbnailCoordinator(
                remote = remote,
                operations =
                    RemoteFolderPickerThumbnailOperations(
                        contextAvailable = { contextAvailable },
                        isAdded = { isAdded },
                        isStarted = { isStarted },
                        launchInit = launchOverride ?: launcher::launch,
                        startService = { remoteItem, auth, port ->
                            started += StartedServe(remoteItem, auth, port)
                        },
                        stopService = { stopCount++ },
                        onDisplaySettings = { snapshot, available ->
                            displayUpdates += snapshot to available
                        },
                        createParams = createParams,
                        logError = { message, _ -> errors += message },
                    ),
            )
    }

    private fun assertArrayEquals(
        expected: Array<String>,
        actual: Array<String>,
    ) {
        assertEquals(expected.toList(), actual.toList())
    }

    @Test
    fun applySettingsAllocatesParamsThenStartsServiceOnceWithExpectedArguments() {
        val snapshot =
            SettingsSnapshot(
                showThumbnails = true,
                wrapFilenames = true,
                thumbnailSizeLimit = 42L,
            )
        val harness = Harness()

        harness.coordinator.onStart()
        assertTrue(harness.launcher.blocks.isEmpty())
        harness.coordinator.applySettings(snapshot)
        assertEquals(1, harness.launcher.blocks.size)
        assertEquals(listOf(snapshot to false), harness.displayUpdates)
        assertTrue(harness.started.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())

        harness.launcher.runNext()

        val started = harness.started.single()
        assertEquals("drive", started.remote.name)
        assertEquals("drive", started.remote.typeReadable)
        assertEquals("auth-token", started.auth)
        assertEquals(29180, started.port)
        assertArrayEquals(arrayOf("auth-token/drive", "29180"), harness.coordinator.serverParams())
        assertTrue(harness.coordinator.paramsAvailable())
        assertEquals(
            listOf(snapshot to false, snapshot to true),
            harness.displayUpdates,
        )

        harness.coordinator.onStart()
        assertTrue(harness.launcher.blocks.isEmpty())
        assertEquals(1, harness.started.size)
    }

    @Test
    fun safdavRemoteReportsParamsAvailableWithoutAllocatingOrStartingService() {
        val harness = Harness(remote = RemoteItem("saf", "local-saf"))
        val snapshot = SettingsSnapshot(showThumbnails = true)

        harness.coordinator.applySettings(snapshot)
        harness.coordinator.onStart()

        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/saf", "0"), harness.coordinator.serverParams())
        assertEquals(listOf(snapshot to true), harness.displayUpdates)
    }

    @Test
    fun disablingThumbnailsStopsServiceAndReenablingWaitsForStartedLifecycle() {
        val enabled = SettingsSnapshot(showThumbnails = true)
        val harness = Harness()
        harness.coordinator.applySettings(enabled)
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)

        val disabled = SettingsSnapshot(showThumbnails = false, wrapFilenames = false)
        harness.coordinator.applySettings(disabled)

        assertEquals(1, harness.stopCount)
        assertEquals(disabled to true, harness.displayUpdates.last())
        harness.coordinator.onStop()
        assertEquals(1, harness.stopCount)

        harness.isStarted = false
        val reenabled = SettingsSnapshot(showThumbnails = true)
        harness.coordinator.applySettings(reenabled)
        assertEquals(1, harness.started.size)
        assertEquals(1, harness.stopCount)
        assertTrue(harness.launcher.blocks.isEmpty())

        harness.isStarted = true
        harness.coordinator.onStart()
        assertEquals(2, harness.started.size)
        assertEquals(1, harness.stopCount)
    }

    @Test
    fun missingContextAllocatesParamsButDefersServiceStartUntilContextReturns() {
        val harness = Harness()
        harness.contextAvailable = false
        val snapshot = SettingsSnapshot(showThumbnails = true)

        harness.coordinator.applySettings(snapshot)
        harness.launcher.runNext()

        assertTrue(harness.started.isEmpty())
        assertTrue(harness.coordinator.paramsAvailable())
        assertEquals(snapshot to true, harness.displayUpdates.last())
        assertArrayEquals(arrayOf("auth-token/drive", "29180"), harness.coordinator.serverParams())

        harness.contextAvailable = true
        harness.coordinator.onStart()
        assertEquals(1, harness.started.size)
    }

    @Test
    fun stoppingWithoutContextClearsRunningStateWithoutCallingStopService() {
        val harness = Harness()
        val snapshot = SettingsSnapshot(showThumbnails = true)
        harness.coordinator.applySettings(snapshot)
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)

        harness.contextAvailable = false
        harness.coordinator.onStop()
        assertEquals(0, harness.stopCount)

        harness.contextAvailable = true
        harness.coordinator.onStart()
        assertEquals(2, harness.started.size)
    }

    @Test
    fun portAllocationFailureIsContainedAndRetrySucceeds() {
        var attempts = 0
        val harness =
            Harness(
                createParams = {
                    attempts++
                    if (attempts == 1) {
                        error("no port available")
                    }
                    RemoteFolderPickerThumbnailParams("retry-auth", 30000)
                },
            )
        val snapshot = SettingsSnapshot(showThumbnails = true)

        harness.coordinator.applySettings(snapshot)
        harness.launcher.runNext()

        assertEquals(1, attempts)
        assertTrue(harness.started.isEmpty())
        assertEquals(listOf(snapshot to false), harness.displayUpdates)
        assertEquals(listOf("Unable to allocate thumbnail server port"), harness.errors)
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())

        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)
        harness.launcher.runNext()

        assertEquals(2, attempts)
        assertEquals(1, harness.started.size)
        assertEquals("retry-auth", harness.started.single().auth)
        assertEquals(30000, harness.started.single().port)
        assertEquals(snapshot to true, harness.displayUpdates.last())
    }

    @Test
    fun notAddedFragmentDoesNotLaunchParameterAllocation() {
        val harness = Harness()
        harness.isAdded = false
        val snapshot = SettingsSnapshot(showThumbnails = true)

        harness.coordinator.applySettings(snapshot)
        harness.coordinator.onStart()

        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertEquals(listOf(snapshot to false), harness.displayUpdates)
    }

    @Test
    fun detachedFragmentDiscardsLateParamsAndCanAllocateAgainAfterReattach() {
        val harness = Harness()
        val snapshot = SettingsSnapshot(showThumbnails = true)
        harness.coordinator.applySettings(snapshot)
        assertEquals(1, harness.launcher.blocks.size)

        harness.isAdded = false
        harness.launcher.runNext()

        assertTrue(harness.started.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())
        assertEquals(listOf(snapshot to false), harness.displayUpdates)

        harness.isAdded = true
        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)
        assertTrue(harness.coordinator.paramsAvailable())
    }

    @Test
    fun disabledSettingsBeforeStartNeitherAllocateNorStartService() {
        val harness = Harness()
        val snapshot = SettingsSnapshot(showThumbnails = false, wrapFilenames = true)

        harness.coordinator.applySettings(snapshot)
        harness.coordinator.onStart()

        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertEquals(0, harness.stopCount)
        assertEquals(listOf(snapshot to false), harness.displayUpdates)
    }

    @Test
    fun destroyingViewCancelsPendingParameterAllocation() =
        runTest {
            val allocationStarted = CompletableDeferred<Unit>()
            val pendingParams = CompletableDeferred<RemoteFolderPickerThumbnailParams>()
            val harness =
                Harness(
                    createParams = {
                        allocationStarted.complete(Unit)
                        pendingParams.await()
                    },
                    launchOverride = { block -> backgroundScope.launch { block() } },
                )
            val snapshot = SettingsSnapshot(showThumbnails = true)

            harness.coordinator.applySettings(snapshot)
            runCurrent()
            assertTrue(allocationStarted.isCompleted)

            harness.coordinator.onDestroyView()
            pendingParams.complete(RemoteFolderPickerThumbnailParams("late-auth", 12345))
            advanceUntilIdle()

            assertTrue(harness.started.isEmpty())
            assertEquals(listOf(snapshot to false), harness.displayUpdates)
            assertFalse(harness.coordinator.paramsAvailable())
            assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())
        }
}
