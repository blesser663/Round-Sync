package ca.pkay.rcloneexplorer.ui

import android.os.Build
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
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

internal fun formatLogTimestamp(timestamp: Long): String? =
    when {
        timestamp < 0 -> {
            null
        }

        Build.VERSION.SDK_INT >= 24 -> {
            val dateFormat =
                android.icu.text.DateFormat.getDateTimeInstance(
                    android.icu.text.DateFormat.MEDIUM,
                    android.icu.text.DateFormat.MEDIUM,
                )
            dateFormat.format(Date(timestamp))
        }

        else -> {
            SimpleDateFormat("dd.MM.yyyy - HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
        }
    }

@Composable
internal fun LogScreen(
    state: LogViewModel.UiState,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            items(state.entries) { entry ->
                LogRow(entry)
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
private fun LogRow(entry: LogEntryUi) {
    val detailedTimestamp = remember(entry.timestamp) { formatLogTimestamp(entry.timestamp) }
    val showTimestampLabel = stringResource(R.string.a11y_log_show_timestamp)
    Column(modifier = Modifier.fillMaxWidth()) {
        LogRowContent(
            entry = entry,
            detailedTimestamp = detailedTimestamp,
            showTimestampLabel = showTimestampLabel,
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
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
                .padding(start = 16.dp, top = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (iconRes != 0) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            LogRowTitle(
                entry = entry,
                detailedTimestamp = detailedTimestamp,
                showTimestampLabel = showTimestampLabel,
            )
            Text(
                text = entry.details,
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
            Spacer(Modifier.width(16.dp))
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
