package ca.pkay.rcloneexplorer.ui

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal const val LOG_UNDATED_KEY = "undated"

internal data class LogDayLabels(
    val today: String,
    val yesterday: String,
    val undated: String,
)

internal data class LogListItem(
    val key: String,
    val entry: LogEntryUi,
)

internal data class LogDayGroup(
    val key: String,
    val label: String,
    val items: List<LogListItem>,
)

internal fun groupLogEntries(
    entries: List<LogEntryUi>,
    nowMillis: Long,
    labels: LogDayLabels,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault(),
): List<LogDayGroup> {
    if (entries.isEmpty()) return emptyList()
    val todayKey = calendarDayKey(nowMillis, timeZone)
    val yesterdayCalendar =
        Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -1)
        }
    val yesterdayKey = calendarDayKey(yesterdayCalendar)
    val dateFormatter =
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).apply {
            this.timeZone = timeZone
        }
    val groups = LinkedHashMap<String, MutableList<LogListItem>>()
    val groupLabels = LinkedHashMap<String, String>()
    val duplicateOrdinals = HashMap<String, Int>()
    entries
        .withIndex()
        .sortedWith(LogEntryOrder)
        .forEach { indexed ->
            val entry = indexed.value
            val key: String
            val label: String
            if (entry.timestamp < 0) {
                key = LOG_UNDATED_KEY
                label = labels.undated
            } else {
                key = calendarDayKey(entry.timestamp, timeZone)
                label =
                    when (key) {
                        todayKey -> labels.today
                        yesterdayKey -> labels.yesterday
                        else -> dateFormatter.format(Date(entry.timestamp))
                    }
            }
            groupLabels[key] = label
            val baseKey =
                "log-row-${entry.timestamp}-${entry.type}-${entry.title.hashCode()}-${entry.details.hashCode()}"
            val duplicateOrdinal = duplicateOrdinals.getOrDefault(baseKey, 0)
            duplicateOrdinals[baseKey] = duplicateOrdinal + 1
            val itemKey = if (duplicateOrdinal == 0) baseKey else "$baseKey-$duplicateOrdinal"
            groups.getOrPut(key) { mutableListOf() }.add(LogListItem(itemKey, entry))
        }
    return groups.map { (key, items) ->
        LogDayGroup(
            key = key,
            label = groupLabels.getValue(key),
            items = items,
        )
    }
}

internal fun calendarDayKey(
    timestamp: Long,
    timeZone: TimeZone,
): String {
    val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = timestamp }
    return calendarDayKey(calendar)
}

private fun calendarDayKey(calendar: Calendar): String =
    "${calendar.get(Calendar.YEAR)}-${calendar.get(Calendar.DAY_OF_YEAR)}"

private val LogEntryOrder =
    Comparator<IndexedValue<LogEntryUi>> { first, second ->
        val firstUndated = first.value.timestamp < 0
        val secondUndated = second.value.timestamp < 0
        when {
            firstUndated != secondUndated -> if (firstUndated) 1 else -1
            firstUndated -> first.index.compareTo(second.index)
            else -> second.value.timestamp.compareTo(first.value.timestamp)
        }
    }
