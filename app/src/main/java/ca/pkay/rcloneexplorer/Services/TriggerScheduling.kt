package ca.pkay.rcloneexplorer.Services

import java.util.Calendar
import java.util.TimeZone

/** Pure timing calculations for trigger work scheduling. */
internal object TriggerScheduling {
    const val MIN_INTERVAL_MILLIS = 15 * 60 * 1000L
    const val DAY_MILLIS = 24 * 60 * 60 * 1000L

    fun intervalMillis(minutes: Int): Long =
        maxOf(minutes.toLong() * 60_000L, MIN_INTERVAL_MILLIS)

    fun nextDailyDelayMillis(
        triggerTimeMinutes: Int,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val now = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val target = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, triggerTimeMinutes / 60)
            set(Calendar.MINUTE, triggerTimeMinutes % 60)
        }
        var difference = target.timeInMillis - nowMillis
        if (difference < 0) {
            difference += DAY_MILLIS
        }
        // A trigger that just ran should wait a full day before running again.
        if (now.get(Calendar.MINUTE) == triggerTimeMinutes % 60) {
            difference = DAY_MILLIS
        }
        return difference
    }
}
