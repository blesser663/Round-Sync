package ca.pkay.rcloneexplorer.Services

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class TriggerSchedulingTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun time(hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 14, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun intervalsRespectWorkManagerMinimum() {
        assertEquals(15 * 60_000L, TriggerScheduling.intervalMillis(5))
        assertEquals(15 * 60_000L, TriggerScheduling.intervalMillis(15))
        assertEquals(60 * 60_000L, TriggerScheduling.intervalMillis(60))
    }

    @Test
    fun dailyDelayUsesNextOccurrence() {
        val now = time(10, 15)
        assertEquals(45 * 60_000L, TriggerScheduling.nextDailyDelayMillis(11 * 60, now, utc))
        assertEquals(23 * 60 * 60_000L + 45 * 60_000L,
            TriggerScheduling.nextDailyDelayMillis(10 * 60, now, utc))
    }

    @Test
    fun dailyTriggerInCurrentMinuteWaitsFullDay() {
        val now = time(10, 30, 20)
        assertEquals(TriggerScheduling.DAY_MILLIS,
            TriggerScheduling.nextDailyDelayMillis(10 * 60 + 30, now, utc))
    }
}
