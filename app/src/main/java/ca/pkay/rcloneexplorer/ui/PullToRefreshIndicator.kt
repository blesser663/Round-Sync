package ca.pkay.rcloneexplorer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo

/**
 * Material3 1.2's default pull-to-refresh indicator keeps a 0.3 alpha ghost visible at rest
 * and always exposes progress semantics. Hide it completely and clear progress semantics until
 * the user pulls or a refresh is active, so idle screens do not announce phantom progress.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun Modifier.pullToRefreshIndicatorVisibility(state: PullToRefreshState): Modifier {
    val indicatorSemantics = pullToRefreshIndicatorSemantics(state.isRefreshing, state.progress)
    return graphicsLayer {
        alpha = if (indicatorSemantics != null) 1f else 0f
    }.clearAndSetSemantics {
        if (indicatorSemantics != null) {
            progressBarRangeInfo = indicatorSemantics
        }
    }
}

internal fun pullToRefreshIndicatorSemantics(
    isRefreshing: Boolean,
    progress: Float,
): ProgressBarRangeInfo? =
    when {
        isRefreshing -> ProgressBarRangeInfo.Indeterminate
        progress > 0f -> ProgressBarRangeInfo(progress, 0f..1f)
        else -> null
    }
