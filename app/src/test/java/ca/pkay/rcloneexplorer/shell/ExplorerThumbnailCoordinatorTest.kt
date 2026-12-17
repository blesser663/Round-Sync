package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.ExplorerThumbnailParams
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExplorerThumbnailCoordinatorTest {
    private val appContext: Context get() = ApplicationProvider.getApplicationContext()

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

    @Suppress("LongParameterList")
    private inner class Harness(
        val remote: RemoteItem = RemoteItem("drive", "drive"),
        initialSettings: SettingsSnapshot = SettingsSnapshot(showThumbnails = true),
        var hostContext: Context? = appContext,
        var isAdded: Boolean = true,
        var isStarted: Boolean = true,
        var startAtRoot: Boolean = false,
        private val createParams: suspend () -> ExplorerThumbnailParams = {
            ExplorerThumbnailParams("auth-token", 29180)
        },
        launchInit: ((suspend () -> Unit) -> Job)? = null,
    ) {
        val launcher = ManualInitLauncher()
        val displayUpdates = mutableListOf<Pair<SettingsSnapshot, Boolean>>()
        val started = mutableListOf<Intent>()
        val stopped = mutableListOf<Intent>()
        val coordinator =
            ExplorerThumbnailCoordinator(
                remote = remote,
                initialSettings = initialSettings,
                contextProvider = { hostContext },
                isAddedProvider = { isAdded },
                isStartedProvider = { isStarted },
                launchInit = launchInit ?: launcher::launch,
                onDisplaySettings = { snapshot, available -> displayUpdates += snapshot to available },
                startAtRootProvider = { startAtRoot },
                startService = { _, intent -> started += intent },
                stopService = { _, intent -> stopped += intent },
                createParams = createParams,
            )
    }

    @Test
    fun startAllocatesParamsThenStartsServiceOnceWithExpectedExtras() {
        val snapshot =
            SettingsSnapshot(
                showThumbnails = true,
                wrapFilenames = true,
                thumbnailSizeLimit = 42L,
            )
        val harness = Harness(initialSettings = snapshot, startAtRoot = true)

        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.displayUpdates.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(
            arrayOf("/drive", "0"),
            harness.coordinator.serverParams(),
        )

        harness.launcher.runNext()

        val startedIntent = harness.started.single()
        assertEquals(
            ThumbnailsLoadingService::class.java.name,
            startedIntent.component?.className,
        )
        val startedRemote = startedIntent.getParcelableExtra<RemoteItem>(ThumbnailsLoadingService.REMOTE_ARG)
        assertEquals(harness.remote.name, startedRemote?.name)
        assertEquals(harness.remote.type, startedRemote?.type)
        assertEquals("auth-token", startedIntent.getStringExtra(ThumbnailsLoadingService.HIDDEN_PATH))
        assertEquals(29180, startedIntent.getIntExtra(ThumbnailsLoadingService.SERVER_PORT, 0))
        assertTrue(startedIntent.getBooleanExtra(ThumbnailsLoadingService.SERVE_ROOT_MODE, false))
        assertArrayEquals(
            arrayOf("auth-token/drive", "29180"),
            harness.coordinator.serverParams(),
        )
        assertTrue(harness.coordinator.paramsAvailable())
        assertEquals(listOf(snapshot to true), harness.displayUpdates)

        harness.coordinator.onStart()
        assertTrue(harness.launcher.blocks.isEmpty())
        assertEquals(1, harness.started.size)
    }

    @Test
    fun safdavRemoteReportsThumbnailsAvailableWithoutStartingServeService() {
        val harness =
            Harness(
                remote = RemoteItem("saf", "local-saf"),
                initialSettings = SettingsSnapshot(showThumbnails = true),
            )

        harness.coordinator.onStart()
        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.coordinator.paramsAvailable())
        assertArrayEquals(
            arrayOf("/saf", "0"),
            harness.coordinator.serverParams(),
        )

        val snapshot = SettingsSnapshot(showThumbnails = true)
        harness.coordinator.applySettings(snapshot)
        assertEquals(listOf(snapshot to true), harness.displayUpdates)
        assertTrue(harness.started.isEmpty())
    }

    @Test
    fun disablingThumbnailsStopsServiceAndReenablingWaitsForStartedLifecycle() {
        val initial = SettingsSnapshot(showThumbnails = true)
        val harness = Harness(initialSettings = initial)
        harness.coordinator.onStart()
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)
        assertEquals(listOf(initial to true), harness.displayUpdates)

        val disabled = SettingsSnapshot(showThumbnails = false, wrapFilenames = false)
        harness.coordinator.applySettings(disabled)

        val stoppedIntent = harness.stopped.single()
        assertEquals(
            ThumbnailsLoadingService::class.java.name,
            stoppedIntent.component?.className,
        )
        assertEquals(listOf(initial to true, disabled to true), harness.displayUpdates)
        harness.coordinator.onStop()
        assertEquals(1, harness.stopped.size)

        harness.isStarted = false
        val enabled = SettingsSnapshot(showThumbnails = true)
        harness.coordinator.applySettings(enabled)
        assertEquals(1, harness.started.size)
        assertEquals(1, harness.stopped.size)
        assertTrue(harness.launcher.blocks.isEmpty())

        harness.isStarted = true
        harness.coordinator.onStart()
        assertEquals(2, harness.started.size)
        assertEquals(1, harness.stopped.size)
        assertTrue(harness.launcher.blocks.isEmpty())
    }

    @Test
    fun missingHostContextAllocatesParamsButDefersServiceStartUntilContextReturns() {
        val harness =
            Harness(
                initialSettings = SettingsSnapshot(showThumbnails = true),
                hostContext = null,
            )

        harness.coordinator.onStart()
        harness.launcher.runNext()

        assertTrue(harness.started.isEmpty())
        assertTrue(harness.coordinator.paramsAvailable())
        assertEquals(1, harness.displayUpdates.size)

        harness.hostContext = appContext
        harness.coordinator.onStart()
        assertEquals(1, harness.started.size)
    }

    @Test
    fun portAllocationFailureIsContainedAndRetrySucceeds() {
        var attempts = 0
        val harness =
            Harness(
                initialSettings = SettingsSnapshot(showThumbnails = true),
                createParams = {
                    attempts++
                    if (attempts == 1) {
                        throw IllegalStateException("no port available")
                    }
                    ExplorerThumbnailParams("retry-auth", 30000)
                },
            )

        harness.coordinator.onStart()
        harness.launcher.runNext()

        assertEquals(1, attempts)
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.displayUpdates.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())

        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)
        harness.launcher.runNext()

        assertEquals(2, attempts)
        val startedIntent = harness.started.single()
        assertEquals("retry-auth", startedIntent.getStringExtra(ThumbnailsLoadingService.HIDDEN_PATH))
        assertEquals(30000, startedIntent.getIntExtra(ThumbnailsLoadingService.SERVER_PORT, 0))
        assertEquals(1, harness.displayUpdates.size)
    }

    @Test
    fun notAddedFragmentDoesNotLaunchParameterAllocation() {
        val harness =
            Harness(
                initialSettings = SettingsSnapshot(showThumbnails = true),
                isAdded = false,
            )

        harness.coordinator.onStart()

        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.displayUpdates.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
    }

    @Test
    fun detachedFragmentDiscardsLateParamsAndCanAllocateAgainAfterReattach() {
        val harness = Harness(initialSettings = SettingsSnapshot(showThumbnails = true))
        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)

        harness.isAdded = false
        harness.launcher.runNext()

        assertTrue(harness.displayUpdates.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertFalse(harness.coordinator.paramsAvailable())
        assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())

        harness.isAdded = true
        harness.coordinator.onStart()
        assertEquals(1, harness.launcher.blocks.size)
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)
        assertTrue(harness.coordinator.paramsAvailable())
    }

    @Test
    fun disabledSettingsBeforeStartNeitherAllocateNorStartService() {
        val harness = Harness(initialSettings = SettingsSnapshot(showThumbnails = false))

        harness.coordinator.onStart()
        val snapshot = SettingsSnapshot(showThumbnails = false, wrapFilenames = true)
        harness.coordinator.applySettings(snapshot)

        assertTrue(harness.launcher.blocks.isEmpty())
        assertTrue(harness.started.isEmpty())
        assertTrue(harness.stopped.isEmpty())
        assertEquals(listOf(snapshot to false), harness.displayUpdates)
    }

    @Test
    fun destroyingViewCancelsPendingParameterAllocation() =
        runTest {
            val allocationStarted = CompletableDeferred<Unit>()
            val pendingParams = CompletableDeferred<ExplorerThumbnailParams>()
            val harness =
                Harness(
                    initialSettings = SettingsSnapshot(showThumbnails = true),
                    createParams = {
                        allocationStarted.complete(Unit)
                        pendingParams.await()
                    },
                    launchInit = { block ->
                        backgroundScope.launch { block() }
                    },
                )

            harness.coordinator.onStart()
            runCurrent()
            assertTrue(allocationStarted.isCompleted)

            harness.coordinator.onDestroyView()
            pendingParams.complete(ExplorerThumbnailParams("late-auth", 12345))
            advanceUntilIdle()

            assertTrue(harness.started.isEmpty())
            assertTrue(harness.displayUpdates.isEmpty())
            assertFalse(harness.coordinator.paramsAvailable())
            assertArrayEquals(arrayOf("/drive", "0"), harness.coordinator.serverParams())
        }

    private fun assertArrayEquals(
        expected: Array<String>,
        actual: Array<String>,
    ) {
        assertEquals(expected.toList(), actual.toList())
    }
}
