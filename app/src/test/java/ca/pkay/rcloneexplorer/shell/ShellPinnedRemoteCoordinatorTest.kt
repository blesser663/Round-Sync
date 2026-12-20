package ca.pkay.rcloneexplorer.shell

import ca.pkay.rcloneexplorer.Items.RemoteItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShellPinnedRemoteCoordinatorTest {
    private class RecordingHost : ShellPinnedRemoteHost {
        val events = mutableListOf<String>()
        val rendered = mutableListOf<List<RemoteItem>>()
        val opened = mutableListOf<RemoteItem>()
        val populated = mutableListOf<List<RemoteItem>>()
        val reported = mutableListOf<String>()
        var remotes: List<RemoteItem> = emptyList()
        var loadGate: CompletableDeferred<Unit>? = null
        var missingShortcut = false

        override suspend fun loadRemotes(): List<RemoteItem> {
            loadGate?.await()
            events += "load"
            return remotes
        }

        override suspend fun populateShortcuts(remotes: List<RemoteItem>) {
            populated += remotes
            events += "populate"
        }

        override suspend fun reportShortcutUsage(remoteName: String) {
            reported += remoteName
            events += "report:$remoteName"
        }

        override suspend fun runWhenResumed(block: () -> Unit) {
            events += "resume"
            block()
        }

        override fun renderPinnedRemotes(remotes: List<RemoteItem>) {
            rendered += remotes
            events += "render:${remotes.map { it.name }}"
        }

        override fun openRemote(remote: RemoteItem) {
            opened += remote
            events += "open:${remote.name}"
        }

        override fun onShortcutRemoteMissing() {
            missingShortcut = true
            events += "missing"
        }
    }

    private fun remote(
        name: String,
        pinned: Boolean = false,
    ): RemoteItem = RemoteItem(name, "drive").setDrawerPinned(pinned)

    @Test
    fun refreshRendersSortedRemotesOnceResumed() =
        runTest {
            val host =
                RecordingHost().apply {
                    remotes = listOf(remote("zeta"), remote("alpha", pinned = true), remote("middle"))
                }
            val coordinator = ShellPinnedRemoteCoordinator(host, StandardTestDispatcher(testScheduler))

            coordinator.refresh(this)
            advanceUntilIdle()

            assertEquals(listOf("load", "resume", "render:[alpha, middle, zeta]"), host.events)
            assertEquals(
                listOf("alpha", "middle", "zeta"),
                host.rendered.single().map { it.name },
            )
            assertTrue(host.opened.isEmpty())
            assertTrue(host.populated.isEmpty())
            assertTrue(host.reported.isEmpty())
            assertFalse(host.missingShortcut)
        }

    @Test
    fun shortcutLaunchRefreshesShortcutsReportsUsageAndOpensMatchingRemote() =
        runTest {
            val host =
                RecordingHost().apply {
                    remotes = listOf(remote("zeta"), remote("work", pinned = true))
                }
            val coordinator = ShellPinnedRemoteCoordinator(host, StandardTestDispatcher(testScheduler))

            coordinator.refresh(this, refreshShortcuts = true, shortcut = "work")
            advanceUntilIdle()

            assertEquals(
                listOf("load", "populate", "report:work", "resume", "open:work", "render:[work, zeta]"),
                host.events,
            )
            assertEquals(listOf("zeta", "work"), host.populated.single().map { it.name })
            assertEquals(listOf("work"), host.reported)
            assertEquals("work", host.opened.single().name)
            assertEquals(listOf("work", "zeta"), host.rendered.single().map { it.name })
            assertFalse(host.missingShortcut)
        }

    @Test
    fun missingShortcutKeepsExistingPinsAndReportsFailureAfterResume() =
        runTest {
            val host =
                RecordingHost().apply {
                    remotes = listOf(remote("work", pinned = true))
                }
            val coordinator = ShellPinnedRemoteCoordinator(host, StandardTestDispatcher(testScheduler))

            coordinator.refresh(this, refreshShortcuts = true, shortcut = "deleted")
            advanceUntilIdle()

            assertEquals(listOf("load", "populate", "resume", "missing"), host.events)
            assertTrue(host.missingShortcut)
            assertTrue(host.rendered.isEmpty())
            assertTrue(host.opened.isEmpty())
            assertTrue(host.reported.isEmpty())
        }

    @Test
    fun secondRefreshCancelsInFlightSnapshotSoStaleRemotesNeverRender() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val host =
                RecordingHost().apply {
                    remotes = listOf(remote("stale", pinned = true))
                    loadGate = gate
                }
            val coordinator = ShellPinnedRemoteCoordinator(host, StandardTestDispatcher(testScheduler))

            coordinator.refresh(this)
            runCurrent()
            val firstGate = requireNotNull(host.loadGate)
            host.loadGate = null
            host.remotes = listOf(remote("fresh", pinned = true))

            coordinator.refresh(this)
            advanceUntilIdle()
            firstGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("load", "resume", "render:[fresh]"), host.events)
            assertEquals(listOf("fresh"), host.rendered.single().map { it.name })
        }

    @Test
    fun cancelPreventsPendingRefreshFromRendering() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val host =
                RecordingHost().apply {
                    remotes = listOf(remote("stale", pinned = true))
                    loadGate = gate
                }
            val coordinator = ShellPinnedRemoteCoordinator(host, StandardTestDispatcher(testScheduler))

            coordinator.refresh(this)
            runCurrent()
            coordinator.cancel()
            gate.complete(Unit)
            advanceUntilIdle()

            assertTrue(host.events.isEmpty())
            assertTrue(host.rendered.isEmpty())
            assertTrue(host.opened.isEmpty())
        }
}
