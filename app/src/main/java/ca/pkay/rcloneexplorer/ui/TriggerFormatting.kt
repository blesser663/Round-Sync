package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.text.format.DateFormat
import java.util.Calendar
import java.util.Date

internal fun formatTriggerTime(
    context: Context,
    minutesOfDay: Int,
): String {
    val calendar = Calendar.getInstance()
    calendar.set(Calendar.HOUR_OF_DAY, minutesOfDay / 60)
    calendar.set(Calendar.MINUTE, minutesOfDay % 60)
    val dateFormat = DateFormat.getTimeFormat(context)
    return dateFormat.format(Date(calendar.timeInMillis))
}
