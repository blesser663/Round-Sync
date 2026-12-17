package ca.pkay.rcloneexplorer.shell

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

private fun shellSystemBarTypes(): Int = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

/**
 * Applies side/bottom system bar insets to the non-Compose content below the shell top bar.
 * The Compose top bar owns the top inset so the fragment area must not add it again.
 *
 * When the shell bottom navigation is visible it owns the bottom inset, so callers can pass
 * [includeBottom] to suppress the fragment's bottom padding for that destination. Callers can
 * also reserve [additionalLeft] space for the tablet navigation rail.
 */
internal fun applyShellContentInsets(
    view: View,
    includeBottom: () -> Boolean,
    additionalLeft: () -> Int = { 0 },
) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
        val bars = insets.getInsets(shellSystemBarTypes())
        val bottom = if (includeBottom()) bars.bottom else 0
        target.setPadding(bars.left + additionalLeft(), 0, bars.right, bottom)
        insets
    }
}

internal fun applyShellContentInsets(view: View) {
    applyShellContentInsets(view, includeBottom = { true })
}

/**
 * Applies side/bottom system bar insets plus IME inset to scrollable content below the shell top bar,
 * keeping focused fields clear of the keyboard when the window is edge-to-edge.
 */
internal fun applyShellContentInsetsWithIme(view: View) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
        val bars = insets.getInsets(shellSystemBarTypes())
        val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        target.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, imeBottom))
        insets
    }
}

/** Applies all system bar insets to full-screen overlays that cover the Compose shell. */
internal fun applyShellFullScreenInsets(view: View) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
        val bars = insets.getInsets(shellSystemBarTypes())
        target.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
}
