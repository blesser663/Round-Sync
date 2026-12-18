package ca.pkay.rcloneexplorer.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Shared finite motion timings; the design system intentionally avoids infinite animations. */
object RoundSyncMotion {
    const val QUICK_MILLIS = 120
    const val STANDARD_MILLIS = 180
    const val EMPHASIS_MILLIS = 260
    const val PRESSED_SCALE = 0.98f
    const val DISABLED_ALPHA = 0.38f
}

/**
 * Subtle finite press feedback for cards and list surfaces. It never starts an infinite
 * animation, keeping Compose tests and Robolectric looper idling deterministic.
 */
@Composable
fun Modifier.roundSyncPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) RoundSyncMotion.PRESSED_SCALE else 1f,
        animationSpec = tween(durationMillis = RoundSyncMotion.QUICK_MILLIS),
        label = "roundSyncPressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
