package ca.pkay.rcloneexplorer.shell

import android.view.View
import ca.pkay.rcloneexplorer.R

/** Pure layout rules shared by shell window insets and navigation chrome visibility. */
internal object ShellLayoutPolicy {
    const val WIDE_LAYOUT_MIN_WIDTH_DP = 600
    const val NAVIGATION_RAIL_WIDTH_DP = 80

    fun isWideLayout(smallestScreenWidthDp: Int): Boolean = smallestScreenWidthDp >= WIDE_LAYOUT_MIN_WIDTH_DP

    fun showsNavigationChrome(destination: ShellDestination?): Boolean =
        destination != null && destination != ShellDestination.EXPLORER

    fun railWidthPx(density: Float): Int = (NAVIGATION_RAIL_WIDTH_DP * density + 0.5f).toInt()
}

/**
 * Applies shell content insets and toggles the bottom navigation/rail for the
 * active destination so MainActivity only wires lifecycle and fragment state.
 */
internal class ShellInsetsCoordinator(
    private val root: View,
    private val destinationProvider: () -> ShellDestination?,
    private val wideLayoutProvider: () -> Boolean,
    private val densityProvider: () -> Float,
) {
    private val content: View? get() = root.findViewById(R.id.flFragment)
    private val lockedConfig: View? get() = root.findViewById(R.id.locked_config)
    private val bottomNavigation: View? get() = root.findViewById(R.id.shell_bottom_nav)
    private val navigationRail: View? get() = root.findViewById(R.id.shell_nav_rail)

    fun apply() {
        content?.let { view ->
            applyShellContentInsets(
                view = view,
                includeBottom = { !isBottomNavigationVisible() },
                additionalLeft = { if (isNavigationRailVisible()) railWidthPx() else 0 },
            )
        }
        lockedConfig?.let(::applyShellFullScreenInsets)
    }

    fun updateNavigationVisibility(destination: ShellDestination? = destinationProvider()) {
        val showNavigation = ShellLayoutPolicy.showsNavigationChrome(destination)
        val wide = wideLayoutProvider()
        bottomNavigation?.visibility = if (showNavigation && !wide) View.VISIBLE else View.GONE
        navigationRail?.visibility = if (showNavigation && wide) View.VISIBLE else View.GONE
        content?.requestApplyInsets()
    }

    fun isBottomNavigationVisible(): Boolean {
        if (wideLayoutProvider()) return false
        val destination = destinationProvider()
        return ShellLayoutPolicy.showsNavigationChrome(destination)
    }

    fun isNavigationRailVisible(): Boolean {
        if (!wideLayoutProvider()) return false
        val destination = destinationProvider()
        return ShellLayoutPolicy.showsNavigationChrome(destination)
    }

    fun railWidthPx(): Int = ShellLayoutPolicy.railWidthPx(densityProvider())
}
