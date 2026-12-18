package ca.pkay.rcloneexplorer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Material3 1.2's default pull-to-refresh indicator keeps a 0.3 alpha ghost visible at rest.
 * Hide it completely until the user pulls or a refresh is active.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal fun Modifier.pullToRefreshIndicatorVisibility(state: PullToRefreshState): Modifier =
    graphicsLayer {
        alpha = if (state.isRefreshing || state.progress > 0f) 1f else 0f
    }
