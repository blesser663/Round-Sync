package ca.pkay.rcloneexplorer.services

import android.content.ComponentCallbacks2
import android.util.SparseArray
import ca.pkay.rcloneexplorer.RcloneRcd
import ca.pkay.rcloneexplorer.Services.RcdJobStats
import ca.pkay.rcloneexplorer.Services.RcdServiceLifecyclePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class RcdServicePresentationTest {
    private fun nanos(seconds: Long): Long = TimeUnit.SECONDS.toNanos(seconds)

    @Test
    fun memoryPressureHonorsRecentUseGracePeriods() {
        val started = 1_000L
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
                started,
                started + nanos(600),
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                started,
                started + nanos(60),
            ),
        )
        assertTrue(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                started,
                started + nanos(60) + 1,
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                started,
                started + nanos(30),
            ),
        )
        assertTrue(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                started,
                started + nanos(30) + 1,
            ),
        )
        assertFalse(
            RcdServiceLifecyclePolicy.shouldShutdownOnTrim(
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE - 1,
                started,
                started + nanos(600),
            ),
        )
    }

    @Test
    fun jobStatisticsClassifyRunningSucceededAndFailedJobs() {
        val status = SparseArray<RcloneRcd.JobStatusResponse>()
        status.put(1, job(1, finished = false, success = false))
        status.put(2, job(2, finished = true, success = true))
        status.put(3, job(3, finished = true, success = false, error = "boom"))

        assertEquals(RcdJobStats(running = 1, finished = 1, failed = 1), RcdJobStats.from(status))
    }

    @Test
    fun emptyJobListHasZeroStatistics() {
        assertEquals(RcdJobStats(0, 0, 0), RcdJobStats.from(SparseArray()))
    }

    private fun job(
        id: Int,
        finished: Boolean,
        success: Boolean,
        error: String? = null,
    ): RcloneRcd.JobStatusResponse =
        RcloneRcd.JobStatusResponse().apply {
            this.id = id
            this.finished = finished
            this.success = success
            this.error = error
        }
}
