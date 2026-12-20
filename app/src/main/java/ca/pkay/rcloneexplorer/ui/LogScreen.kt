@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBanner
import ca.pkay.rcloneexplorer.designsystem.RoundSyncBannerTone
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFilterChip
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSearchField
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.TimeZone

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

@Composable
internal fun LogScreen(
    state: LogViewModel.UiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeState = rememberLogTimeState(state.entries)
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
                        iconRes = R.drawable.ic_twotone_rounded_cloud_sync_24,
                        title = stringResource(R.string.wave8_activity_empty_title),
                        message = stringResource(R.string.wave8_activity_empty_message),
                    )
                }

                else -> {
                    LogEntryList(
                        state = state,
                        timeState = timeState,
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

internal data class LogTimeState(
    val nowMillis: Long,
    val timeZone: TimeZone,
    val locale: Locale,
)

@Composable
private fun rememberLogTimeState(entries: List<LogEntryUi>): LogTimeState {
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) { Locale.getDefault() }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var timeZone by remember { mutableStateOf(TimeZone.getDefault()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    nowMillis = System.currentTimeMillis()
                    timeZone = TimeZone.getDefault()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(entries) {
        nowMillis = System.currentTimeMillis()
        timeZone = TimeZone.getDefault()
    }
    LaunchedEffect(nowMillis, timeZone) {
        delay(60_000L)
        nowMillis = System.currentTimeMillis()
        timeZone = TimeZone.getDefault()
    }
    return LogTimeState(nowMillis = nowMillis, timeZone = timeZone, locale = locale)
}

@Composable
private fun rememberLogGroups(
    entries: List<LogEntryUi>,
    timeState: LogTimeState,
): List<LogDayGroup> {
    val labels =
        LogDayLabels(
            today = stringResource(R.string.wave8_activity_today),
            yesterday = stringResource(R.string.wave8_activity_yesterday),
            undated = stringResource(R.string.wave8_activity_undated),
        )
    return remember(entries, timeState.nowMillis, labels, timeState.locale, timeState.timeZone) {
        groupLogEntries(
            entries = entries,
            nowMillis = timeState.nowMillis,
            labels = labels,
            locale = timeState.locale,
            timeZone = timeState.timeZone,
        )
    }
}

@Suppress("LongMethod")
@Composable
private fun LogEntryList(
    state: LogViewModel.UiState,
    timeState: LogTimeState,
    onRetry: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(LogSeverityFilter.ALL.name) }
    val filter = remember(filterName) { LogSeverityFilter.valueOf(filterName) }
    val timestampFormatter =
        remember(timeState.locale, timeState.timeZone) {
            LogTimestampFormatter(locale = timeState.locale, timeZone = timeState.timeZone)
        }
    val filteredEntries =
        remember(state.entries, query, filter) {
            filterLogEntries(state.entries, query, filter)
        }
    val sections = rememberLogGroups(filteredEntries, timeState)
    Column(
        modifier =
            Modifier
                .widthIn(max = ListContentMaxWidth)
                .fillMaxSize(),
    ) {
        LogListControls(
            query = query,
            onQueryChange = { query = it },
            filter = filter,
            onFilterChange = { filterName = it.name },
            count = filteredEntries.size,
        )
        if (filteredEntries.isEmpty()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
            ) {
                if (state.loadFailed) {
                    LogRefreshFailedBanner(onRetry = onRetry)
                }
                LogFilteredEmptyState(
                    showClearFilters = query.isNotBlank() || filter != LogSeverityFilter.ALL,
                    onClearFilters = {
                        query = ""
                        filterName = LogSeverityFilter.ALL.name
                    },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = RoundSyncSpacing.ExtraLarge),
                )
            }
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentPadding =
                    PaddingValues(
                        start = RoundSyncSpacing.PageHorizontal,
                        end = RoundSyncSpacing.PageHorizontal,
                        top = RoundSyncSpacing.Small,
                        bottom = 88.dp,
                    ),
            ) {
                if (state.loadFailed) {
                    item(key = "refresh-failed") {
                        LogRefreshFailedBanner(onRetry = onRetry)
                    }
                }
                sections.forEachIndexed { sectionIndex, section ->
                    item(key = "day-${section.key}") {
                        LogDayHeading(
                            label = section.label,
                            modifier =
                                Modifier.padding(
                                    top = if (sectionIndex == 0) RoundSyncSpacing.ExtraSmall else 18.dp,
                                    bottom = RoundSyncSpacing.Small,
                                ),
                        )
                    }
                    itemsIndexed(
                        items = section.items,
                        key = { _, item -> item.key },
                    ) { index, item ->
                        LogRow(
                            entry = item.entry,
                            position = logRowPosition(index, section.items.size),
                            timestampFormatter = timestampFormatter,
                            nowMillis = timeState.nowMillis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogFilteredEmptyState(
    showClearFilters: Boolean,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.log_no_results_title),
            description = stringResource(R.string.log_no_results_message),
            iconRes = R.drawable.ic_wave8_search,
            modifier = Modifier.widthIn(max = 360.dp),
            action =
                if (showClearFilters) {
                    {
                        RoundSyncButton(
                            text = stringResource(R.string.log_clear_filters),
                            onClick = onClearFilters,
                        )
                    }
                } else {
                    null
                },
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
private fun LogDayHeading(
    label: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        modifier =
            modifier
                .padding(horizontal = 2.dp)
                .semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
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

@Suppress("LongMethod")
@Composable
private fun LogRow(
    entry: LogEntryUi,
    position: LogRowPosition,
    timestampFormatter: LogTimestampFormatter,
    nowMillis: Long,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val detailsNeedFull = remember(entry.details) { logEntryNeedsFullDetails(entry.details) }
    var detailsOverflowed by remember(entry.details) { mutableStateOf(false) }
    val expandable = detailsNeedFull || detailsOverflowed
    val fullTitle =
        remember(entry.title, entry.details) {
            logEntryTitle(entry.title, entry.details)
        }.ifBlank { stringResource(R.string.wave8_activity_untitled) }
    val tokens = RoundSyncTokens.colors
    val shape = logRowShape(position)
    val detailedTimestamp =
        remember(entry.timestamp, timestampFormatter) {
            timestampFormatter.format(entry.timestamp)
        }
    val dateLabel =
        remember(entry.timestamp, nowMillis) {
            logDateLabel(entry.timestamp) { DateUtils.getRelativeTimeSpanString(it) }
        }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, shape)
                .clip(shape)
                .logGroupBorder(position = position, color = tokens.border),
    ) {
        LogRowHeader(
            entry = entry,
            title = fullTitle,
            expanded = expanded && expandable,
            expandable = expandable,
            dateLabel = dateLabel,
            detailedTimestamp = detailedTimestamp,
            onDetailsOverflow = { if (!detailsOverflowed) detailsOverflowed = true },
            onToggle = {
                if (expandable) {
                    expanded = !expanded
                }
            },
        )
        if (expanded && expandable) {
            LogExpandedDetails(
                details = entry.details,
                detailedTimestamp = detailedTimestamp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LogRowActions(
            entry = entry,
            detailedTimestamp = detailedTimestamp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (position == LogRowPosition.FIRST || position == LogRowPosition.MIDDLE) {
            HorizontalDivider(
                thickness = 1.dp,
                color = tokens.border,
            )
        }
    }
}

@Suppress("LongMethod", "LongParameterList")
@Composable
private fun LogRowHeader(
    entry: LogEntryUi,
    title: String,
    expanded: Boolean,
    expandable: Boolean,
    dateLabel: String,
    detailedTimestamp: String?,
    onDetailsOverflow: () -> Unit,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val preview =
        remember(entry.title, entry.details) {
            if (entry.title.isBlank()) "" else logEntryPreview(entry.details)
        }
    val expandLabel = stringResource(logExpandLabelRes(expanded))
    val expandedState = stringResource(logExpandedStateRes(expanded))
    val showTitleLabel = stringResource(R.string.a11y_log_show_title)
    val showTimestampLabel = stringResource(R.string.a11y_log_show_timestamp)
    val revealTitle: () -> Unit = {
        logTitleRevealAction(title) { fullTitle ->
            Toasty.info(context, fullTitle).show()
        }.invoke()
    }
    val revealTimestamp: (() -> Unit)? =
        detailedTimestamp?.let { timestamp ->
            {
                Toasty.info(context, timestamp).show()
            }
        }
    val toggleModifier =
        if (expandable) {
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = expandLabel,
                onClick = onToggle,
            )
        } else {
            Modifier
        }
    val headerSemantics =
        if (expandable) {
            Modifier.semantics {
                stateDescription = expandedState
                customActions =
                    buildList {
                        add(
                            CustomAccessibilityAction(showTitleLabel) {
                                revealTitle()
                                true
                            },
                        )
                        if (detailedTimestamp != null) {
                            add(
                                CustomAccessibilityAction(showTimestampLabel) {
                                    revealTimestamp?.invoke()
                                    true
                                },
                            )
                        }
                    }
            }
        } else {
            Modifier
        }
    val headerModifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = RoundSyncSpacing.ListRowMinHeight)
            .then(toggleModifier)
            .then(headerSemantics)
            .padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 10.dp)
    Column(modifier = headerModifier) {
        LogRowSummaryRow(
            type = entry.type,
            title = title,
            preview = preview,
            dateLabel = dateLabel,
            expanded = expanded,
            expandable = expandable,
            showTitleLabel = showTitleLabel,
            showTimestampLabel = showTimestampLabel,
            onTitleClick = if (expandable) null else revealTitle,
            onTimestampClick = if (expandable) null else revealTimestamp,
            onDetailsOverflow = onDetailsOverflow,
        )
    }
}

@Suppress("LongMethod", "LongParameterList")
@Composable
private fun LogRowSummaryRow(
    type: Int,
    title: String,
    preview: String,
    dateLabel: String,
    expanded: Boolean,
    expandable: Boolean,
    showTitleLabel: String,
    showTimestampLabel: String,
    onTitleClick: (() -> Unit)?,
    onTimestampClick: (() -> Unit)?,
    onDetailsOverflow: () -> Unit,
) {
    val tokens = RoundSyncTokens.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogStatusIcon(type)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            LogRowTitleLine(
                title = title,
                dateLabel = dateLabel,
                expanded = expanded,
                expandable = expandable,
                showTitleLabel = showTitleLabel,
                showTimestampLabel = showTimestampLabel,
                onTitleClick = onTitleClick,
                onTimestampClick = onTimestampClick,
            )
            if (preview.isNotEmpty()) {
                val previewModifier = Modifier.padding(top = 2.dp)
                if (expandable) {
                    Text(
                        text = preview,
                        modifier = previewModifier,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    SelectionContainer(modifier = previewModifier) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { layoutResult ->
                                if (layoutResult.hasVisualOverflow) {
                                    onDetailsOverflow()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Suppress("LongMethod", "LongParameterList")
@Composable
private fun LogRowTitleLine(
    title: String,
    dateLabel: String,
    expanded: Boolean,
    expandable: Boolean,
    showTitleLabel: String,
    showTimestampLabel: String,
    onTitleClick: (() -> Unit)?,
    onTimestampClick: (() -> Unit)?,
) {
    val tokens = RoundSyncTokens.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        val titleModifier =
            Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .then(
                    if (onTitleClick != null) {
                        Modifier.logActionClick(
                            onClickLabel = showTitleLabel,
                            onClick = onTitleClick,
                        )
                    } else {
                        Modifier
                    },
                )
        Text(
            text = title,
            modifier = titleModifier,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (dateLabel.isNotEmpty()) {
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            val timestampModifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .then(
                        if (onTimestampClick != null) {
                            Modifier.logActionClick(
                                onClickLabel = showTimestampLabel,
                                onClick = onTimestampClick,
                            )
                        } else {
                            Modifier
                        },
                    )
            Text(
                text = dateLabel,
                modifier = timestampModifier,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (expandable) {
            Spacer(Modifier.width(RoundSyncSpacing.ExtraSmall))
            Icon(
                painter = painterResource(R.drawable.ic_arrow_right),
                contentDescription = null,
                modifier =
                    Modifier
                        .size(20.dp)
                        .rotate(if (expanded) 270f else 90f),
                tint = tokens.secondaryText,
            )
        }
    }
}

@Composable
private fun LogStatusIcon(type: Int) {
    val iconRes = logIconRes(type)
    val statusLabelRes = logStatusLabelRes(type)
    val statusLabel = if (statusLabelRes != null) stringResource(statusLabelRes) else null
    if (iconRes != 0) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = statusLabel,
            modifier = Modifier.size(24.dp),
            tint =
                if (type == SyncLog.TYPE_ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
        )
    } else {
        Spacer(Modifier.size(24.dp))
    }
}

@Composable
private fun LogExpandedDetails(
    details: String,
    detailedTimestamp: String?,
    modifier: Modifier = Modifier,
) {
    val tokens = RoundSyncTokens.colors
    val noDetailsLabel = stringResource(R.string.wave8_activity_no_details)
    val timestampUnavailableLabel = stringResource(R.string.wave8_activity_timestamp_unavailable)
    val loggedAtLabel =
        if (detailedTimestamp != null) {
            stringResource(R.string.wave8_activity_logged_at, detailedTimestamp)
        } else {
            timestampUnavailableLabel
        }
    val detailsText = if (details.isBlank()) noDetailsLabel else details.trim()
    Column(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        HorizontalDivider(
            thickness = 1.dp,
            color = tokens.border.copy(alpha = 0.5f),
        )
        SelectionContainer {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = detailsText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.secondaryText,
                )
                Spacer(Modifier.height(RoundSyncSpacing.Small))
                Text(
                    text = loggedAtLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.secondaryText,
                )
            }
        }
    }
}

@Composable
private fun LogRowActions(
    entry: LogEntryUi,
    detailedTimestamp: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copyLabel = stringResource(R.string.log_copy_details)
    val shareLabel = stringResource(R.string.log_share_details)
    val copiedLabel = stringResource(R.string.log_copied)
    val chooserTitle = stringResource(R.string.log_share_chooser_title)
    Row(
        modifier = modifier.fillMaxWidth(),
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
