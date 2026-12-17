@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.os.Build
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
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
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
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
                        actionLabel = if (onRetry != null) stringResource(R.string.log_retry) else null,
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
        Column(
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(RoundSyncSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    modifier = Modifier.padding(top = RoundSyncSpacing.Small),
                ) {
                    Text(text = actionLabel)
                }
            }
        }
    }
}

@Composable
private fun LogEntryList(
    state: LogViewModel.UiState,
    timestampFormatter: LogTimestampFormatter,
    onRetry: (() -> Unit)?,
) {
    LazyColumn(
        modifier =
            Modifier
                .widthIn(max = ListContentMaxWidth)
                .fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        if (state.loadFailed) {
            item(key = "log-refresh-error") {
                LogRefreshFailedBanner(onRetry = onRetry)
            }
        }
        items(state.entries) { entry ->
            LogRow(entry = entry, timestampFormatter = timestampFormatter)
        }
    }
}

@Composable
private fun LogRefreshFailedBanner(onRetry: (() -> Unit)?) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = RoundSyncSpacing.Medium, vertical = RoundSyncSpacing.Small),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = RoundSyncSpacing.Medium, end = RoundSyncSpacing.Small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.log_refresh_failed),
                modifier = Modifier.weight(1f).padding(vertical = RoundSyncSpacing.Small),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                ) {
                    Text(text = stringResource(R.string.log_retry))
                }
            }
        }
    }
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
    val detailedTimestamp =
        remember(entry.timestamp, timestampFormatter) {
            timestampFormatter.format(entry.timestamp)
        }
    val showTimestampLabel = stringResource(R.string.a11y_log_show_timestamp)
    Column(modifier = Modifier.fillMaxWidth()) {
        LogRowContent(
            entry = entry,
            detailedTimestamp = detailedTimestamp,
            showTimestampLabel = showTimestampLabel,
        )
        Spacer(Modifier.height(RoundSyncSpacing.Medium))
        HorizontalDivider(modifier = Modifier.padding(horizontal = RoundSyncSpacing.Medium))
    }
}

@Composable
private fun LogRowContent(
    entry: LogEntryUi,
    detailedTimestamp: String?,
    showTimestampLabel: String,
) {
    val iconRes = logIconRes(entry.type)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = RoundSyncSpacing.Medium,
                    top = RoundSyncSpacing.Medium,
                    end = RoundSyncSpacing.Medium,
                ),
        verticalAlignment = Alignment.Top,
    ) {
        if (iconRes != 0) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(RoundSyncSpacing.Medium))
        } else {
            Spacer(Modifier.width(40.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            LogRowTitle(
                entry = entry,
                detailedTimestamp = detailedTimestamp,
                showTimestampLabel = showTimestampLabel,
            )
            if (entry.details.isNotBlank()) {
                Text(
                    text = entry.details,
                    modifier = Modifier.padding(top = RoundSyncSpacing.Small),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LogRowTitle(
    entry: LogEntryUi,
    detailedTimestamp: String?,
    showTimestampLabel: String,
) {
    val context = LocalContext.current
    val showTitleLabel = stringResource(R.string.a11y_log_show_title)
    val dateLabel =
        remember(entry.timestamp) {
            logDateLabel(entry.timestamp) { DateUtils.getRelativeTimeSpanString(it) }
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.title,
            modifier =
                Modifier
                    .weight(1f)
                    .logActionClick(
                        onClickLabel = showTitleLabel,
                        onClick =
                            logTitleRevealAction(entry.title) { fullTitle ->
                                Toasty.info(context, fullTitle).show()
                            },
                    ),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (dateLabel.isNotEmpty()) {
            Spacer(Modifier.width(RoundSyncSpacing.Medium))
            val timestampModifier =
                if (detailedTimestamp != null) {
                    Modifier.logActionClick(onClickLabel = showTimestampLabel) {
                        Toasty.info(context, detailedTimestamp).show()
                    }
                } else {
                    Modifier
                }
            Text(
                text = dateLabel,
                modifier = timestampModifier,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
