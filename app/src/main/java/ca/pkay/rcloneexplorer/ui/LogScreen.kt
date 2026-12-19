@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncGroupedList
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSearchField
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncStatusTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun logEntryUi(entry: JSONObject): LogEntryUi =
    LogEntryUi(
        title = entry.optString(SyncLog.TITLE),
        details = entry.optString(SyncLog.CONTENT),
        timestamp = entry.optLong(SyncLog.TIMESTAMP, -1L),
        type = entry.optInt(SyncLog.TYPE, -1),
    )

internal fun logIconRes(type: Int): Int =
    when (type) {
        SyncLog.TYPE_ERROR -> R.drawable.ic_twotone_error_24
        SyncLog.TYPE_INFO -> R.drawable.ic_twotone_info_24
        else -> 0
    }

internal fun logDateLabel(
    timestamp: Long,
    relativeTime: (Long) -> CharSequence,
): String = if (timestamp >= 0) relativeTime(timestamp).toString() else ""

internal enum class LogSeverityFilter(
    val labelRes: Int,
) {
    ALL(R.string.log_filter_all),
    INFO(R.string.log_filter_info),
    ERRORS(R.string.log_filter_errors),
}

internal fun filterLogEntries(
    entries: List<LogEntryUi>,
    query: String,
    filter: LogSeverityFilter,
): List<LogEntryUi> {
    val trimmed = query.trim()
    return entries.filter { entry ->
        val matchesFilter =
            when (filter) {
                LogSeverityFilter.ALL -> true
                LogSeverityFilter.INFO -> entry.type == SyncLog.TYPE_INFO
                LogSeverityFilter.ERRORS -> entry.type == SyncLog.TYPE_ERROR
            }
        val matchesQuery =
            trimmed.isEmpty() ||
                entry.title.contains(trimmed, ignoreCase = true) ||
                entry.details.contains(trimmed, ignoreCase = true)
        matchesFilter && matchesQuery
    }
}

internal fun formatLogEntryForCopy(
    entry: LogEntryUi,
    detailedTimestamp: String?,
): String =
    buildString {
        append(entry.title)
        if (!detailedTimestamp.isNullOrBlank()) {
            append('\n')
            append(detailedTimestamp)
        }
        if (entry.details.isNotBlank()) {
            append('\n')
            append(entry.details)
        }
    }

/** Reusable timestamp formatter so log rows do not create a DateFormat for every item. */
internal class LogTimestampFormatter {
    private val modernFormatter: android.icu.text.DateFormat? =
        if (Build.VERSION.SDK_INT >= 24) {
            android.icu.text.DateFormat.getDateTimeInstance(
                android.icu.text.DateFormat.MEDIUM,
                android.icu.text.DateFormat.MEDIUM,
            )
        } else {
            null
        }
    private val legacyFormatter: SimpleDateFormat? =
        if (Build.VERSION.SDK_INT < 24) {
            SimpleDateFormat("dd.MM.yyyy - HH:mm:ss", Locale.getDefault())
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

@Composable
internal fun LogScreen(
    state: LogViewModel.UiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                state.showLoading -> {
                    RoundSyncLoadingState(label = stringResource(R.string.log_loading))
                }

                state.showError -> {
                    LogMessageState(
                        iconRes = R.drawable.ic_twotone_error_24,
                        title = stringResource(R.string.log_error_title),
                        message = stringResource(R.string.log_error_message),
                        actionLabel = stringResource(R.string.log_retry),
                        onAction = onRetry,
                    )
                }

                state.showEmpty -> {
                    LogMessageState(
                        iconRes = R.drawable.ic_twotone_info_24,
                        title = stringResource(R.string.log_empty_title),
                        message = stringResource(R.string.log_empty_message),
                    )
                }

                else -> {
                    val timestampFormatter = remember { LogTimestampFormatter() }
                    LogEntryList(
                        state = state,
                        timestampFormatter = timestampFormatter,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }
}

@Composable
private fun LogMessageState(
    iconRes: Int,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = title,
            description = message,
            iconRes = iconRes,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            action =
                if (actionLabel != null && onAction != null) {
                    {
                        RoundSyncButton(
                            text = actionLabel,
                            onClick = onAction,
                        )
                    }
                } else {
                    null
                },
        )
    }
}

@Composable
private fun LogEntryList(
    state: LogViewModel.UiState,
    timestampFormatter: LogTimestampFormatter,
    onRetry: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(LogSeverityFilter.ALL.name) }
    val filter = remember(filterName) { LogSeverityFilter.valueOf(filterName) }
    val filteredEntries =
        remember(state.entries, query, filter) {
            filterLogEntries(state.entries, query, filter)
        }
    Column(
        modifier =
            Modifier
                .widthIn(max = ListContentMaxWidth)
                .fillMaxSize(),
    ) {
        if (state.loadFailed) {
            LogRefreshFailedBanner(onRetry = onRetry)
        }
        LogListControls(
            query = query,
            onQueryChange = { query = it },
            filter = filter,
            onFilterChange = { filterName = it.name },
            count = filteredEntries.size,
        )
        if (filteredEntries.isEmpty()) {
            LogFilteredEmptyState()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = RoundSyncSpacing.PageHorizontal,
                        end = RoundSyncSpacing.PageHorizontal,
                        top = RoundSyncSpacing.Small,
                        bottom = 88.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            ) {
                itemsIndexed(
                    items = filteredEntries,
                    key = { index, entry -> "${entry.timestamp}-${entry.title}-$index" },
                ) { _, entry ->
                    LogRow(entry = entry, timestampFormatter = timestampFormatter)
                }
            }
        }
    }
}

@Composable
private fun LogFilteredEmptyState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.log_no_results_title),
            description = stringResource(R.string.log_no_results_message),
            iconRes = R.drawable.ic_wave8_search,
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun LogListControls(
    query: String,
    onQueryChange: (String) -> Unit,
    filter: LogSeverityFilter,
    onFilterChange: (LogSeverityFilter) -> Unit,
    count: Int,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.PageHorizontal, vertical = RoundSyncSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
    ) {
        RoundSyncSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.log_search_placeholder),
            onClear = { onQueryChange("") },
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogSeverityFilter.values().forEach { option ->
                RoundSyncFilterChip(
                    label = stringResource(option.labelRes),
                    selected = option == filter,
                    onClick = { onFilterChange(option) },
                )
            }
            Spacer(Modifier.width(RoundSyncSpacing.ExtraSmall))
            Text(
                text = stringResource(R.string.log_entry_count, count),
                style = MaterialTheme.typography.labelMedium,
                color = RoundSyncTokens.colors.secondaryText,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LogRefreshFailedBanner(onRetry: () -> Unit) {
    RoundSyncBanner(
        text = stringResource(R.string.log_refresh_failed),
        tone = RoundSyncBannerTone.Error,
        iconRes = R.drawable.ic_twotone_error_24,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.PageHorizontal, vertical = RoundSyncSpacing.Small),
        action = {
            RoundSyncButton(
                text = stringResource(R.string.log_retry),
                onClick = onRetry,
                style = RoundSyncButtonStyle.Outlined,
            )
        },
    )
}

internal fun logTitleRevealAction(
    title: String,
    onReveal: (String) -> Unit,
): () -> Unit =
    {
        if (title.isNotBlank()) {
            onReveal(title)
        }
    }

internal fun Modifier.logActionClick(
    onClickLabel: String,
    onClick: () -> Unit,
): Modifier =
    clickable(
        role = Role.Button,
        onClickLabel = onClickLabel,
        onClick = onClick,
    )

@Composable
private fun LogRow(
    entry: LogEntryUi,
    timestampFormatter: LogTimestampFormatter,
) {
    val context = LocalContext.current
    val detailedTimestamp =
        remember(entry.timestamp, timestampFormatter) {
            timestampFormatter.format(entry.timestamp)
        }
    val showTimestampLabel = stringResource(R.string.a11y_log_show_timestamp)
    val showTitleLabel = stringResource(R.string.a11y_log_show_title)
    val dateLabel =
        remember(entry.timestamp) {
            logDateLabel(entry.timestamp) { DateUtils.getRelativeTimeSpanString(it) }
        }
    RoundSyncGroupedList(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = RoundSyncSpacing.Small),
        ) {
            LogRowHeader(
                entry = entry,
                dateLabel = dateLabel,
                detailedTimestamp = detailedTimestamp,
                timestampActionLabel = showTimestampLabel,
            )
            LogRowTitle(
                entry = entry,
                titleActionLabel = showTitleLabel,
                context = context,
            )
            if (entry.details.isNotBlank()) {
                LogDetails(details = entry.details)
            }
            LogRowActions(
                entry = entry,
                detailedTimestamp = detailedTimestamp,
                context = context,
            )
        }
    }
}

@Composable
private fun LogRowHeader(
    entry: LogEntryUi,
    dateLabel: String,
    detailedTimestamp: String?,
    timestampActionLabel: String,
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogSeverityTag(entry.type)
        Spacer(Modifier.weight(1f))
        if (dateLabel.isNotEmpty()) {
            val timestampModifier =
                if (detailedTimestamp != null) {
                    Modifier.logActionClick(onClickLabel = timestampActionLabel) {
                        Toasty.info(context, detailedTimestamp).show()
                    }
                } else {
                    Modifier
                }
            Text(
                text = dateLabel,
                modifier =
                    timestampModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(vertical = 12.dp),
                style = MaterialTheme.typography.labelMedium,
                color = RoundSyncTokens.colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LogRowTitle(
    entry: LogEntryUi,
    titleActionLabel: String,
    context: Context,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .logActionClick(
                    onClickLabel = titleActionLabel,
                    onClick =
                        logTitleRevealAction(entry.title) { fullTitle ->
                            Toasty.info(context, fullTitle).show()
                        },
                ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = entry.title,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LogRowActions(
    entry: LogEntryUi,
    detailedTimestamp: String?,
    context: Context,
) {
    val clipboard = LocalClipboardManager.current
    val copyLabel = stringResource(R.string.log_copy_details)
    val shareLabel = stringResource(R.string.log_share_details)
    val copiedLabel = stringResource(R.string.log_copied)
    val chooserTitle = stringResource(R.string.log_share_chooser_title)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                clipboard.setText(
                    AnnotatedString(formatLogEntryForCopy(entry, detailedTimestamp)),
                )
                Toasty.info(context, copiedLabel).show()
            },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wave8_copy),
                contentDescription = copyLabel,
                tint = RoundSyncTokens.colors.secondaryText,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(
            onClick = {
                shareLogEntry(context, entry, detailedTimestamp, chooserTitle)
            },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wave8_share),
                contentDescription = shareLabel,
                tint = RoundSyncTokens.colors.secondaryText,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LogSeverityTag(type: Int) {
    val iconRes = logIconRes(type)
    if (iconRes == 0) return
    val isError = type == SyncLog.TYPE_ERROR
    RoundSyncStatusChip(
        text =
            stringResource(
                if (isError) R.string.log_severity_error else R.string.log_severity_info,
            ),
        tone = if (isError) RoundSyncStatusTone.Error else RoundSyncStatusTone.Ok,
        iconRes = iconRes,
    )
}

@Composable
private fun LogDetails(details: String) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = RoundSyncSpacing.Small),
        shape = MaterialTheme.shapes.small,
        color = RoundSyncTokens.colors.disabledBackground.copy(alpha = 0.55f),
        contentColor = RoundSyncTokens.colors.secondaryText,
    ) {
        SelectionContainer {
            Text(
                text = details,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
            )
        }
    }
}

private fun shareLogEntry(
    context: Context,
    entry: LogEntryUi,
    detailedTimestamp: String?,
    chooserTitle: String,
) {
    val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, formatLogEntryForCopy(entry, detailedTimestamp))
        }
    ActivityHelper.tryStartActivity(
        context,
        Intent.createChooser(shareIntent, chooserTitle),
    )
}
