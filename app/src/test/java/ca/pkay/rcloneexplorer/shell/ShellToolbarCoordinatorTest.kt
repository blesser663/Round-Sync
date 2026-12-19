package ca.pkay.rcloneexplorer.shell

import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.menu.MenuBuilder
import androidx.test.core.app.ApplicationProvider
import ca.pkay.rcloneexplorer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShellToolbarCoordinatorTest {
    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
    }

    @Test
    fun syncsMenuActionsAndDispatchesSelectedItemsThroughMenuCallback() {
        val menu = MenuBuilder(context)
        menu.add(Menu.NONE, R.id.action_sort, Menu.NONE, R.string.sort)
        menu.add(Menu.NONE, R.id.action_select_all, Menu.NONE, R.string.select_all)
        var synced: List<ShellActionItem>? = null
        val selected = mutableListOf<Int>()
        val coordinator =
            ShellToolbarCoordinator(
                menuProvider = { menu },
                onActionsChanged = { synced = it },
                onMenuItemSelected = { item: MenuItem ->
                    selected += item.itemId
                    true
                },
            )

        coordinator.syncFromMenu()
        assertEquals(
            listOf(R.id.action_sort, R.id.action_select_all),
            synced?.map { it.itemId },
        )

        assertTrue(coordinator.dispatchAction(R.id.action_sort))
        assertEquals(listOf(R.id.action_sort), selected)
        assertFalse(coordinator.dispatchAction(-1))
    }

    @Test
    fun missingMenuDoesNotPublishOrDispatch() {
        var syncs = 0
        val coordinator =
            ShellToolbarCoordinator(
                menuProvider = { null },
                onActionsChanged = { syncs++ },
                onMenuItemSelected = { true },
            )
        coordinator.syncFromMenu()
        assertFalse(coordinator.dispatchAction(R.id.action_sort))
        assertEquals(0, syncs)
    }
}
