package ca.pkay.rcloneexplorer.shell

import android.view.ContextThemeWrapper
import android.view.View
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
class ShellInsetsCoordinatorTest {
    private val context: ContextThemeWrapper by lazy {
        ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.AppTheme)
    }

    @Test
    fun wideLayoutBreakpointAndRailWidthMatchShellContract() {
        assertFalse(ShellLayoutPolicy.isWideLayout(599))
        assertTrue(ShellLayoutPolicy.isWideLayout(600))
        assertFalse(ShellLayoutPolicy.showsNavigationChrome(null))
        assertFalse(ShellLayoutPolicy.showsNavigationChrome(ShellDestination.EXPLORER))
        assertTrue(ShellLayoutPolicy.showsNavigationChrome(ShellDestination.REMOTES))
        assertEquals(80, ShellLayoutPolicy.railWidthPx(1f))
        assertEquals(240, ShellLayoutPolicy.railWidthPx(3f))
        assertEquals(280, ShellLayoutPolicy.railWidthPx(3.5f))
    }

    @Test
    fun compactLayoutShowsBottomBarOnlyForNonExplorerDestinations() {
        var destination: ShellDestination? = ShellDestination.TASKS
        val root = View.inflate(context, R.layout.activity_main, null)
        val coordinator =
            ShellInsetsCoordinator(
                root = root,
                destinationProvider = { destination },
                wideLayoutProvider = { false },
                densityProvider = { 2f },
            )
        coordinator.apply()
        coordinator.updateNavigationVisibility()

        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.shell_bottom_nav).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.shell_nav_rail).visibility)
        assertTrue(coordinator.isBottomNavigationVisible())
        assertFalse(coordinator.isNavigationRailVisible())

        destination = ShellDestination.EXPLORER
        coordinator.updateNavigationVisibility()
        assertEquals(View.GONE, root.findViewById<View>(R.id.shell_bottom_nav).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.shell_nav_rail).visibility)
    }

    @Test
    fun wideLayoutShowsRailAndSuppressesBottomBar() {
        val root = View.inflate(context, R.layout.activity_main, null)
        val coordinator =
            ShellInsetsCoordinator(
                root = root,
                destinationProvider = { ShellDestination.REMOTES },
                wideLayoutProvider = { true },
                densityProvider = { 2.5f },
            )
        coordinator.apply()
        coordinator.updateNavigationVisibility()

        assertEquals(View.GONE, root.findViewById<View>(R.id.shell_bottom_nav).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.shell_nav_rail).visibility)
        assertFalse(coordinator.isBottomNavigationVisible())
        assertTrue(coordinator.isNavigationRailVisible())
        assertEquals(200, coordinator.railWidthPx())
    }
}
