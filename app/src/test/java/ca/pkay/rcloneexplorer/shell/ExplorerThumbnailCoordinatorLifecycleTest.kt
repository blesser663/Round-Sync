package ca.pkay.rcloneexplorer.shell

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.preferences.SettingsSnapshot
import ca.pkay.rcloneexplorer.ui.ExplorerThumbnailParams
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExplorerThumbnailCoordinatorLifecycleTest {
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
    private inner class Harness {
        val launcher = ManualInitLauncher()
        val started = mutableListOf<Intent>()
        val stopped = mutableListOf<Intent>()
        val coordinator =
            ExplorerThumbnailCoordinator(
                remote = RemoteItem("drive", "drive"),
                initialSettings = SettingsSnapshot(showThumbnails = true),
                contextProvider = { appContext },
                isAddedProvider = { true },
                isStartedProvider = { true },
                launchInit = launcher::launch,
                onDisplaySettings = { _, _ -> },
                startAtRootProvider = { false },
                startService = { _, intent -> started += intent },
                stopService = { _, intent -> stopped += intent },
                createParams = { ExplorerThumbnailParams("auth-token", 29180) },
            )
    }

    @Test
    fun repeatedStartBeforeAllocationCompletesDoesNotLaunchDuplicateAllocation() {
        val harness = Harness()

        harness.coordinator.onStart()
        harness.coordinator.onStart()

        assertEquals(1, harness.launcher.blocks.size)
        harness.launcher.runNext()
        assertTrue(harness.launcher.blocks.isEmpty())
        assertEquals(1, harness.started.size)
    }

    @Test
    fun destroyingViewStopsRunningThumbnailService() {
        val harness = Harness()
        harness.coordinator.onStart()
        harness.launcher.runNext()
        assertEquals(1, harness.started.size)

        harness.coordinator.onDestroyView()

        val stoppedIntent = harness.stopped.single()
        assertEquals(
            ThumbnailsLoadingService::class.java.name,
            stoppedIntent.component?.className,
        )
        harness.coordinator.onStart()
        assertEquals(2, harness.started.size)
    }
}
