package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PullToRefreshIndicatorSemanticsTest {
    @Test
    fun idleIndicatorExposesNoProgressSemantics() {
        assertNull(pullToRefreshIndicatorSemantics(isRefreshing = false, progress = 0f))
    }

    @Test
    fun pulledIndicatorExposesProgressSemantics() {
        assertEquals(
            ProgressBarRangeInfo(0.25f, 0f..1f),
            pullToRefreshIndicatorSemantics(isRefreshing = false, progress = 0.25f),
        )
    }

    @Test
    fun refreshingIndicatorExposesProgressSemantics() {
        assertEquals(
            ProgressBarRangeInfo(0f, 0f..1f),
            pullToRefreshIndicatorSemantics(isRefreshing = true, progress = 0f),
        )
    }
}
