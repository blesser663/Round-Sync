package ca.pkay.rcloneexplorer.shell

import android.os.Bundle
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ShellDrawerCoordinatorTest {
    private val drawer = ShellDrawerController()
    private val coordinator = ShellDrawerCoordinator(drawer)

    private fun render(vararg names: String) {
        val remotes = names.map { RemoteItem(it, "drive").setDrawerPinned(true) }
        coordinator.renderPinnedRemotes(remotes) { "alias for ${it.name}" }
    }

    private fun selectedPin(): Bundle {
        render("beta")
        val pin = drawer.state.pinnedRemotes.single()
        coordinator.select(pin.menuItemId)
        return Bundle().also(coordinator::saveSelection)
    }

    @Test
    fun pinRestoresByRemoteNameAcrossTwoRecreationsBeforeListingArrives() {
        val saved = selectedPin()
        assertEquals("beta", saved.getString("shell_drawer_selection_remote"))
        val pending = ShellDrawerCoordinator(ShellDrawerController())
        pending.restoreSelection(saved)
        val second = Bundle().also(pending::saveSelection)

        val restored = ShellDrawerController()
        val owner = ShellDrawerCoordinator(restored)
        owner.restoreSelection(second)
        assertNull(restored.state.selectedItemId)
        owner.renderPinnedRemotes(listOf(RemoteItem("beta", "drive").setDrawerPinned(true))) { "new alias" }
        val selected = restored.state.pinnedRemotes.single()
        assertEquals(selected.menuItemId, restored.state.selectedItemId)
        assertEquals("new alias", owner.pinnedRemote(selected.menuItemId)?.displayName)
    }

    @Test
    fun newerTopLevelChoiceWinsOverLateRestoredPins() {
        val saved = selectedPin()
        coordinator.invalidatePins()
        coordinator.restoreSelection(saved)
        coordinator.select(R.id.nav_tasks)
        render("alpha", "beta")
        assertEquals(R.id.nav_tasks, drawer.state.selectedItemId)
        assertNull(Bundle().also(coordinator::saveSelection).getString("shell_drawer_selection_remote"))
    }

    @Test
    fun refreshingPinsPreservesIdentityAndNeverRecyclesRemovedClickTargets() {
        selectedPin()
        val oldId = requireNotNull(drawer.state.selectedItemId)
        render("alpha", "beta")
        assertEquals(oldId, drawer.state.selectedItemId)
        assertEquals("beta", coordinator.pinnedRemote(oldId)?.name)
        render("alpha", "gamma")
        assertNull(drawer.state.selectedItemId)
        assertNull(coordinator.selectionFor(oldId))
        assertNull(coordinator.pinnedRemote(oldId))
    }

    @Test
    fun refreshDisablesStaleClicksUntilSelectedRemoteIsResolvedAgain() {
        selectedPin()
        val previous = requireNotNull(drawer.state.selectedItemId)
        coordinator.invalidatePins()
        assertTrue(drawer.state.pinnedRemotes.isEmpty())
        assertNull(drawer.state.selectedItemId)
        render("alpha", "beta")
        val current = requireNotNull(drawer.state.selectedItemId)
        assertEquals("beta", coordinator.pinnedRemote(current)?.name)
        assertNull(coordinator.selectionFor(previous))
        assertEquals(ShellSelection.PinnedRemote(current), coordinator.selectionFor(current))
        val saved = Bundle().also(coordinator::saveSelection)
        assertEquals("beta", saved.getString("shell_drawer_selection_remote"))
        coordinator.select(R.id.nav_tasks)
        coordinator.saveSelection(saved)
        assertNull(saved.getString("shell_drawer_selection_remote"))
        assertEquals(R.id.nav_tasks, saved.getInt("shell_drawer_selection"))
    }
}
