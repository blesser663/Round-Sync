package ca.pkay.rcloneexplorer.Services

import ca.pkay.rcloneexplorer.Items.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone

class TriggerSchedulingTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val zurich = TimeZone.getTimeZone("Europe/Zurich")

    private fun time(
        hour: Int,
        minute: Int,
        second: Int = 0,
    ): Long =
        Calendar
            .getInstance(utc)
            .apply {
                set(2026, Calendar.DECEMBER, 14, hour, minute, second)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

    // Arguments mirror LocalDateTime.of for readable date/time fixtures.
    @Suppress("LongParameterList")
    private fun millis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        nanos: Int = 0,
        zone: ZoneId = ZoneId.of("Europe/Zurich"),
    ): Long =
        LocalDateTime
            .of(year, month, day, hour, minute, second, nanos)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private fun assertNextOccurrence(
        triggerMinutes: Int,
        now: Long,
        expected: Long,
        zone: TimeZone,
    ) {
        val actualDelay = TriggerScheduling.nextDailyDelayMillis(triggerMinutes, now, zone)
        assertEquals(expected - now, actualDelay)
        assertEquals(expected, Instant.ofEpochMilli(now + actualDelay).toEpochMilli())
    }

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
        assertEquals(
            23 * 60 * 60_000L + 45 * 60_000L,
            TriggerScheduling.nextDailyDelayMillis(10 * 60, now, utc),
        )
    }

    @Test
    fun dailyTriggerInCurrentMinuteWaitsForNextDaySelectedTime() {
        val now = time(10, 30, 20)
        val nextDay =
            time(10, 30).let {
                Calendar
                    .getInstance(utc)
                    .apply {
                        timeInMillis = it
                        add(Calendar.DAY_OF_YEAR, 1)
                    }.timeInMillis
            }
        assertNextOccurrence(10 * 60 + 30, now, nextDay, utc)
    }

    @Test
    fun dailyTriggerAtExactSelectedTimeWaitsFullDay() {
        val now = time(10, 30)
        assertNextOccurrence(10 * 60 + 30, now, now + TriggerScheduling.DAY_MILLIS, utc)
    }

    @Test
    fun zurichMorningTriggerTargetsSelectedTimeTodayNotSameMinuteTomorrow() {
        // Regression: now 08:30 with target 10:30 used to compare only minutes,
        // wait 24h and fire at 08:30 the next day.
        val now = millis(2026, 12, 16, 8, 30, 20, nanos = 500_000_000)
        val expected = millis(2026, 12, 16, 10, 30)
        assertNextOccurrence(10 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayClearsSecondsAndMillisInsteadOfCarryingNowFields() {
        val now = millis(2026, 12, 16, 10, 29, 59, nanos = 999_000_000)
        val expected = millis(2026, 12, 16, 10, 30)
        assertNextOccurrence(10 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayAcrossSpringForwardUsesSelectedLocalTime() {
        // Europe/Zurich springs forward on 2026-03-29. From 10:30 on the 28th
        // the next local 10:30 is 23 real hours later, not 11:30.
        val now = millis(2026, 3, 28, 10, 30)
        val expected = millis(2026, 3, 29, 10, 30)
        assertNextOccurrence(10 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayAcrossFallBackUsesSelectedLocalTime() {
        // Europe/Zurich falls back on 2026-10-25. From 10:30 on the 24th the
        // next local 10:30 is 25 real hours later, not 09:30.
        val now = millis(2026, 10, 24, 10, 30)
        val expected = millis(2026, 10, 25, 10, 30)
        assertNextOccurrence(10 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayAcrossMidnightTargetsNextCalendarDate() {
        val now = millis(2026, 12, 16, 23, 30)
        val expected = millis(2026, 12, 17, 0, 15)
        assertNextOccurrence(15, now, expected, zurich)
    }

    @Test
    fun dailyDelayResolvesNonexistentSpringTimeForwardByGap() {
        // 02:30 does not exist on 2026-03-29 in Zurich; it is moved forward by
        // the one-hour gap to 03:30 CEST.
        val now = millis(2026, 3, 29, 1, 30)
        val expected = millis(2026, 3, 29, 3, 30)
        assertNextOccurrence(2 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayUsesEarlierOccurrenceForAmbiguousAutumnTime() {
        // 02:30 occurs twice on 2026-10-25 in Zurich. Before the first
        // occurrence, the earlier (CEST) instant is selected.
        val now = millis(2026, 10, 25, 1, 0)
        val expected =
            LocalDateTime
                .of(2026, 10, 25, 2, 30)
                .atOffset(java.time.ZoneOffset.ofHours(2))
                .toInstant()
                .toEpochMilli()
        assertNextOccurrence(2 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelayUsesSecondOccurrenceWhenFirstAmbiguousTimeAlreadyPassed() {
        // Between the two 02:30 occurrences, the next future occurrence is the
        // later (CET) instant on the same calendar date.
        val now = millis(2026, 10, 25, 2, 45)
        val expected =
            LocalDateTime
                .of(2026, 10, 25, 2, 30)
                .atOffset(java.time.ZoneOffset.ofHours(1))
                .toInstant()
                .toEpochMilli()
        assertNextOccurrence(2 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun dailyDelaySkipsPastBothAmbiguousOccurrencesToNextDay() {
        val now = millis(2026, 10, 25, 3, 0)
        val expected = millis(2026, 10, 26, 2, 30)
        assertNextOccurrence(2 * 60 + 30, now, expected, zurich)
    }

    @Test
    fun weekdayPolicyAppliesToScheduleTriggersOnly() {
        val tuesday =
            Calendar.getInstance(zurich).apply {
                set(2026, Calendar.DECEMBER, 15, 12, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val mondayOnly = 1 shl Trigger.TRIGGER_DAY_MON
        assertFalse(
            TriggerScheduling.shouldRunOnDay(
                Trigger.TRIGGER_TYPE_SCHEDULE,
                mondayOnly,
                tuesday,
            ),
        )
        assertTrue(
            TriggerScheduling.shouldRunOnDay(
                Trigger.TRIGGER_TYPE_INTERVAL,
                mondayOnly,
                tuesday,
            ),
        )
    }

    @Test
    fun weekdayMaskUsesMondayToSundayOrder() {
        val calendar =
            Calendar.getInstance(utc).apply {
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
                        TriggerScheduling.isEnabledOn(1 shl other, calendar),
                    )
                }
            }
        }
    }

    @Test
    fun weekdayMaskPreservesAllDaysAndDisabledDays() {
        val sunday =
            Calendar.getInstance(utc).apply {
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
            TriggerScheduling.namesToCancel(7),
        )
        assertNotEquals(
            TriggerScheduling.scheduleName(7),
            TriggerScheduling.scheduleName(8),
        )
        assertNotEquals(
            TriggerScheduling.scheduleName(7),
            TriggerScheduling.intervalName(7),
        )
    }
}
