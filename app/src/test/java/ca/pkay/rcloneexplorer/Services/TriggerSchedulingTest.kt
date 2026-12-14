package ca.pkay.rcloneexplorer.Services

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun weekdayMaskUsesMondayToSundayOrder() {
        val calendar = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 14, 12, 0)
            set(Calendar.MILLISECOND, 0)
        }
        for (index in 0..6) {
            calendar.set(2026, Calendar.DECEMBER, 14 + index)
            val enabled = TriggerScheduling.isEnabledOn(1 shl index, calendar)
            assertTrue("Day index $index should be enabled", enabled)
            for (other in 0..6) {
                if (other != index) {
                    assertFalse(
                        "Day index $index should not enable $other",
                        TriggerScheduling.isEnabledOn(1 shl other, calendar)
                    )
                }
            }
        }
    }

    @Test
    fun weekdayMaskPreservesAllDaysAndDisabledDays() {
        val sunday = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 20, 12, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertTrue(TriggerScheduling.isEnabledOn(0b01111111, sunday))
        assertTrue(TriggerScheduling.isEnabledOn(0b1000000, sunday))
        assertFalse(TriggerScheduling.isEnabledOn(0b0111111, sunday))
        assertFalse(TriggerScheduling.isEnabledOn(0, sunday))
    }

    @Test
    fun workNamesAreStableAndDistinctPerTrigger() {
        assertEquals("trigger-7", TriggerScheduling.triggerTag(7))
        assertEquals("trigger-schedule-7", TriggerScheduling.scheduleName(7))
        assertEquals("trigger-interval-7", TriggerScheduling.intervalName(7))
        assertEquals(
            listOf("trigger-schedule-7", "trigger-interval-7"),
            TriggerScheduling.namesToCancel(7)
        )
        assertNotEquals(
            TriggerScheduling.scheduleName(7),
            TriggerScheduling.scheduleName(8)
        )
        assertNotEquals(
            TriggerScheduling.scheduleName(7),
            TriggerScheduling.intervalName(7)
        )
    }
}
