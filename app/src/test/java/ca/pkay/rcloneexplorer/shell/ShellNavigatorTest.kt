package ca.pkay.rcloneexplorer.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNavigatorTest {
    @Test
    fun topLevelSelectionResetsStateAndEmitsNavigationEffects() {
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                drawerOpen = true,
                explorerBackStackEntryCount = 2,
            )
        val selection =
            ShellSelection.TopLevel(
                menuItemId = 10,
                destination = ShellDestination.TASKS,
            )

        val transition = ShellNavigator.select(state, selection)

        assertEquals(
            listOf(
                ShellEffect.HideSearch,
                ShellEffect.SetCheckedItem(10),
                ShellEffect.RecordLastOpenFragment(ShellDestination.TASKS),
                ShellEffect.ShowDestination(ShellDestination.TASKS),
                ShellEffect.CloseDrawer,
            ),
            transition.effects,
        )
        assertEquals(ShellDestination.TASKS, transition.state.currentDestination)
        assertFalse(transition.state.drawerOpen)
        assertEquals(0, transition.state.explorerBackStackEntryCount)
    }

    @Test
    fun topLevelSelectionFromNonExplorerDoesNotHideSearch() {
        val state = ShellState(currentDestination = ShellDestination.REMOTES, drawerOpen = true)

        val transition =
            ShellNavigator.select(
                state,
                ShellSelection.TopLevel(menuItemId = 10, destination = ShellDestination.TASKS),
            )

        assertTrue(transition.effects.none { it is ShellEffect.HideSearch })
    }

    @Test
    fun pinnedRemoteFromNonExplorerAddsBackStackEntry() {
        val state = ShellState(currentDestination = ShellDestination.REMOTES, drawerOpen = true)

        val transition = ShellNavigator.select(state, ShellSelection.PinnedRemote(menuItemId = 7))

        assertEquals(
            listOf(
                ShellEffect.SetCheckedItem(7),
                ShellEffect.OpenPinnedRemote(
                    remoteMenuItemId = 7,
                    addToBackStack = true,
                    clearBackStack = false,
                ),
                ShellEffect.CloseDrawer,
            ),
            transition.effects,
        )
        assertEquals(ShellDestination.EXPLORER, transition.state.currentDestination)
        assertFalse(transition.state.drawerOpen)
        assertEquals(1, transition.state.explorerBackStackEntryCount)
    }

    @Test
    fun pinnedRemoteFromRootExplorerDoesNotAddBackStackEntry() {
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                drawerOpen = true,
                explorerBackStackEntryCount = 0,
            )

        val transition = ShellNavigator.select(state, ShellSelection.PinnedRemote(menuItemId = 8))

        val effect = transition.effects.filterIsInstance<ShellEffect.OpenPinnedRemote>().single()
        assertEquals(8, effect.remoteMenuItemId)
        assertFalse(effect.addToBackStack)
        assertFalse(effect.clearBackStack)
        assertEquals(0, transition.state.explorerBackStackEntryCount)
        assertTrue(transition.effects.none { it is ShellEffect.RecordLastOpenFragment })
    }

    @Test
    fun pinnedRemoteFromExplorerWithHistoryClearsBackStackAndAddsEntry() {
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                drawerOpen = true,
                explorerBackStackEntryCount = 3,
            )

        val transition = ShellNavigator.select(state, ShellSelection.PinnedRemote(menuItemId = 9))

        val effect = transition.effects.filterIsInstance<ShellEffect.OpenPinnedRemote>().single()
        assertTrue(effect.addToBackStack)
        assertTrue(effect.clearBackStack)
        assertEquals(1, transition.state.explorerBackStackEntryCount)
    }

    @Test
    fun importAndExportSelectionsRecordRemotesAndStartTransfer() {
        val state =
            ShellState(
                currentDestination = ShellDestination.TASKS,
                drawerOpen = true,
                explorerBackStackEntryCount = 1,
            )

        val importTransition = ShellNavigator.select(state, ShellSelection.ImportConfig(menuItemId = 20))
        val exportTransition = ShellNavigator.select(state, ShellSelection.ExportConfig(menuItemId = 21))

        assertEquals(
            listOf(
                ShellEffect.SetCheckedItem(20),
                ShellEffect.RecordLastOpenFragment(ShellDestination.REMOTES),
                ShellEffect.StartConfigImport,
                ShellEffect.CloseDrawer,
            ),
            importTransition.effects,
        )
        assertEquals(
            listOf(
                ShellEffect.SetCheckedItem(21),
                ShellEffect.RecordLastOpenFragment(ShellDestination.REMOTES),
                ShellEffect.StartConfigExport,
                ShellEffect.CloseDrawer,
            ),
            exportTransition.effects,
        )
        assertEquals(ShellDestination.TASKS, importTransition.state.currentDestination)
        assertEquals(1, importTransition.state.explorerBackStackEntryCount)
        assertFalse(importTransition.state.drawerOpen)
        assertEquals(ShellDestination.TASKS, exportTransition.state.currentDestination)
    }

    @Test
    fun unhandledSelectionOnlyChecksAndClosesDrawer() {
        val state = ShellState(currentDestination = ShellDestination.LOGS, drawerOpen = true)

        val transition = ShellNavigator.select(state, ShellSelection.Unhandled(menuItemId = 30))

        assertEquals(
            listOf(
                ShellEffect.SetCheckedItem(30),
                ShellEffect.CloseDrawer,
            ),
            transition.effects,
        )
        assertEquals(ShellDestination.LOGS, transition.state.currentDestination)
        assertFalse(transition.state.drawerOpen)
    }

    @Test
    fun externalDestinationsOpenTheirActivitiesAndCloseTheDrawer() {
        assertEquals(
            listOf(ShellEffect.OpenSettings, ShellEffect.CloseDrawer),
            ShellNavigator.openExternal(ShellExternalDestination.SETTINGS),
        )
        assertEquals(
            listOf(ShellEffect.OpenAbout, ShellEffect.CloseDrawer),
            ShellNavigator.openExternal(ShellExternalDestination.ABOUT),
        )
    }

    @Test
    fun backWithOpenDrawerClosesDrawerWithoutTouchingExplorer() {
        var explorerCalled = false
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                drawerOpen = true,
                explorerBackStackEntryCount = 2,
            )

        val transition =
            ShellNavigator.handleBack(state) {
                explorerCalled = true
                true
            }

        assertFalse(explorerCalled)
        assertTrue(transition.consumed)
        assertFalse(transition.state.drawerOpen)
        assertEquals(ShellDestination.EXPLORER, transition.state.currentDestination)
        assertEquals(listOf(ShellEffect.CloseDrawer), transition.effects)
    }

    @Test
    fun backInExplorerIsConsumedWhenExplorerHandlesItWithoutHidingSearchChrome() {
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = 1,
            )

        val transition = ShellNavigator.handleBack(state) { true }

        assertTrue(transition.consumed)
        assertEquals(state, transition.state)
        assertTrue("Consumed explorer back owns search dismissal", transition.effects.isEmpty())
    }

    @Test
    fun backInExplorerFallsThroughAndClearsFragmentWhenUnhandled() {
        val state =
            ShellState(
                currentDestination = ShellDestination.EXPLORER,
                explorerBackStackEntryCount = 2,
            )

        val transition = ShellNavigator.handleBack(state) { false }

        assertFalse(transition.consumed)
        assertEquals(null, transition.state.currentDestination)
        assertEquals(0, transition.state.explorerBackStackEntryCount)
        assertEquals(
            listOf(ShellEffect.HideSearch, ShellEffect.ClearCurrentFragment),
            transition.effects,
        )
    }

    @Test
    fun backInTasksAndTriggerReturnsToRemotes() {
        listOf(ShellDestination.TASKS, ShellDestination.TRIGGER).forEach { destination ->
            val state = ShellState(currentDestination = destination)

            val transition = ShellNavigator.handleBack(state) { error("explorer should not be called") }

            assertTrue(transition.consumed)
            assertEquals(ShellDestination.REMOTES, transition.state.currentDestination)
            assertEquals(
                listOf(ShellEffect.ShowDestination(ShellDestination.REMOTES)),
                transition.effects,
            )
        }
    }

    @Test
    fun backOnOtherDestinationsFallsThroughToSystemBack() {
        val destinations =
            listOf(
                null,
                ShellDestination.REMOTES,
                ShellDestination.LOGS,
                ShellDestination.PERMISSIONS,
            )
        destinations.forEach { destination ->
            val state = ShellState(currentDestination = destination)

            val transition = ShellNavigator.handleBack(state) { error("explorer should not be called") }

            assertFalse(transition.consumed)
            assertEquals(state, transition.state)
            assertTrue(transition.effects.isEmpty())
        }
    }
}
