package ca.pkay.rcloneexplorer.ui

import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Reusable timestamp formatter so log rows do not create a DateFormat for every item. */
internal class LogTimestampFormatter(
    private val locale: Locale = Locale.getDefault(),
    private val timeZone: TimeZone = TimeZone.getDefault(),
) {
    private val targetTimeZone: TimeZone = timeZone
    private val modernFormatter: android.icu.text.DateFormat? =
        if (Build.VERSION.SDK_INT >= 24) {
            android.icu.text.DateFormat
                .getDateTimeInstance(
                    android.icu.text.DateFormat.MEDIUM,
                    android.icu.text.DateFormat.MEDIUM,
                    android.icu.util.ULocale
                        .forLocale(locale),
                ).apply {
                    this.timeZone =
                        android.icu.util.TimeZone
                            .getTimeZone(targetTimeZone.id)
                }
        } else {
            null
        }
    private val legacyFormatter: SimpleDateFormat? =
        if (Build.VERSION.SDK_INT < 24) {
            SimpleDateFormat("dd.MM.yyyy - HH:mm:ss", locale).apply {
                this.timeZone = targetTimeZone
            }
        } else {
            null
        }

    fun format(timestamp: Long): String? =
        when {
            timestamp < 0 -> {
                null
            }

            Build.VERSION.SDK_INT >= 24 -> {
                modernFormatter?.format(Date(timestamp))
            }

            else -> {
                legacyFormatter?.format(Date(timestamp))
            }
        }
}

internal fun formatLogTimestamp(timestamp: Long): String? = LogTimestampFormatter().format(timestamp)
