package ca.pkay.rcloneexplorer.Services

import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.workmanager.TriggerWorker
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.TimeZone

/** Pure timing calculations for trigger work scheduling. */
internal object TriggerScheduling {
    const val MIN_INTERVAL_MILLIS = 15 * 60 * 1000L
    const val DAY_MILLIS = 24 * 60 * 60 * 1000L

    fun intervalMillis(minutes: Int): Long = maxOf(minutes.toLong() * 60_000L, MIN_INTERVAL_MILLIS)

    fun isEnabledOn(
        weekdayMask: Int,
        calendar: Calendar = Calendar.getInstance(),
    ): Boolean {
        // Trigger weekdays use Monday=0 through Sunday=6; Calendar uses Sunday=1 through Saturday=7.
        val index = (calendar.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        return (weekdayMask shr index) and 1 == 1
    }

    /**
     * Weekday masks apply to daily schedule triggers only. Interval triggers run
     * continuously and ignore any preserved weekday mask.
     */
    fun shouldRunOnDay(
        triggerType: Int,
        weekdayMask: Int,
        calendar: Calendar = Calendar.getInstance(),
    ): Boolean = triggerType == Trigger.TRIGGER_TYPE_INTERVAL || isEnabledOn(weekdayMask, calendar)

    fun triggerTag(triggerId: Long): String = "trigger-$triggerId"

    fun workerTag(): String = TriggerWorker::class.java.name

    fun scheduleName(triggerId: Long): String = "trigger-schedule-$triggerId"

    fun intervalName(triggerId: Long): String = "trigger-interval-$triggerId"

    fun namesToCancel(triggerId: Long): List<String> = listOf(scheduleName(triggerId), intervalName(triggerId))

    /**
     * Returns the delay to the next future occurrence of [triggerTimeMinutes]
     * on the local calendar, with seconds and milliseconds cleared.
     *
     * Ambiguous autumn times (occurring twice) choose the earliest occurrence
     * still in the future; if the earlier one has passed, the later one on the
     * same date is used. Nonexistent spring times are moved forward by the
     * length of the daylight-saving gap, matching [ZonedDateTime.of].
     */
    fun nextDailyDelayMillis(
        triggerTimeMinutes: Int,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val zone = timeZone.toZoneId()
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val localTime =
            LocalTime.of(
                triggerTimeMinutes.coerceIn(0, 24 * 60 - 1) / 60,
                triggerTimeMinutes.coerceIn(0, 24 * 60 - 1) % 60,
            )
        var date = now.toLocalDate()
        while (true) {
            val next =
                occurrencesOn(date, localTime, zone)
                    .firstOrNull { it.toInstant().toEpochMilli() > nowMillis }
            if (next != null) {
                return next.toInstant().toEpochMilli() - nowMillis
            }
            date = date.plusDays(1)
        }
    }

    private fun occurrencesOn(
        date: java.time.LocalDate,
        time: LocalTime,
        zone: ZoneId,
    ): List<ZonedDateTime> {
        val local = LocalDateTime.of(date, time)
        val offsets = zone.rules.getValidOffsets(local)
        if (offsets.isEmpty()) {
            // Nonexistent local time (spring forward): ZonedDateTime.of shifts
            // forward by the transition gap length.
            return listOf(ZonedDateTime.of(local, zone))
        }
        return offsets
            .map { offset -> ZonedDateTime.ofLocal(local, zone, offset) }
            .sortedBy { it.toInstant() }
    }
}
