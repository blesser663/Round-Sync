package ca.pkay.rcloneexplorer.shell

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

private fun shellSystemBarTypes(): Int = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

/**
 * Applies side/bottom system bar insets to the non-Compose content below the shell top bar.
 * The Compose top bar owns the top inset so the fragment area must not add it again.
 */
internal fun applyShellContentInsets(view: View) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
        val bars = insets.getInsets(shellSystemBarTypes())
        target.setPadding(bars.left, 0, bars.right, bars.bottom)
        insets
    }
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
