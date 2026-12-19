package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellStartupActionCoordinatorTest {
    @Test
    fun queuesActionsUntilContentIsReadyThenDrainsInOrder() {
        val executed = mutableListOf<StartupAction>()
        val coordinator = ShellStartupActionCoordinator { executed += it }

        coordinator.dispatch(StartupAction.START_LOG)
        coordinator.dispatch(StartupAction.NONE)
        coordinator.dispatch(StartupAction.START_IMPORT)
        assertTrue(executed.isEmpty())

        coordinator.setContentReady()
        assertTrue(executed.isEmpty())
        coordinator.drainPending()
        assertEquals(listOf(StartupAction.START_LOG, StartupAction.START_IMPORT), executed)
    }

    @Test
    fun executesImmediatelyAfterContentIsReady() {
        val executed = mutableListOf<StartupAction>()
        val coordinator = ShellStartupActionCoordinator { executed += it }
        coordinator.setContentReady()

        coordinator.dispatch(StartupAction.START_EXPORT)
        coordinator.dispatch(StartupAction.NONE)

        assertEquals(listOf(StartupAction.START_EXPORT), executed)
        coordinator.drainPending()
        assertEquals(listOf(StartupAction.START_EXPORT), executed)
    }
}
