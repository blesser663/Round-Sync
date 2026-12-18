package ca.pkay.rcloneexplorer.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/** Caps a surface to the shared adaptive content width while filling available space below it. */
fun Modifier.roundSyncAdaptiveWidth(maxWidth: Dp = RoundSyncSpacing.FormContentMaxWidth): Modifier =
    widthIn(max = maxWidth).fillMaxWidth()

/**
 * Centers page content on tablets/landscape with a readable max width. Use [roundSyncAdaptiveWidth]
 * inside an existing layout when this outer centering box is not desired.
 */
@Composable
fun RoundSyncAdaptiveContent(
    modifier: Modifier = Modifier,
    maxWidth: Dp = RoundSyncSpacing.FormContentMaxWidth,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier =
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxSize(),
            content = content,
        )
    }
}
