package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun RemoteDestinationScreen(
    state: RemoteDestinationUiState,
    onEvent: (RemoteDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                state.previousDirLabel?.let { label ->
                    PreviousDirectoryBar(
                        label = label,
                        onClick = { onEvent(RemoteDestinationEvent.NavigateUp) },
                    )
                }
            },
            bottomBar = {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ShareDestinationBar(
                        onNewFolder = { onEvent(RemoteDestinationEvent.NewFolder) },
                        onCancel = { onEvent(RemoteDestinationEvent.Cancel) },
                        onSelect = { onEvent(RemoteDestinationEvent.Confirm) },
                        modifier = Modifier.widthIn(max = 600.dp),
                    )
                }
            },
        ) { padding ->
            DestinationContent(
                state = state,
                onEvent = onEvent,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun PreviousDirectoryBar(
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val navigateUpLabel = stringResource(R.string.a11y_navigate_up)
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .clip(shape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = navigateUpLabel,
                    onClick = onClick,
                ),
        shape = shape,
        color = RoundSyncTokens.colors.softAccent,
        contentColor = MaterialTheme.colorScheme.primary,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = null,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            DestinationMiddleEllipsizedText(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(end = 16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DestinationContent(
    state: RemoteDestinationUiState,
    onEvent: (RemoteDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pullState = rememberPullToRefreshState()
    DestinationRefreshEffects(
        state = state,
        pullState = pullState,
        onEvent = onEvent,
    )
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .nestedScroll(pullState.nestedScrollConnection),
    ) {
        val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 720
        val listModifier =
            if (isTablet) {
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .fillMaxHeight()
            } else {
                Modifier.fillMaxSize()
            }
        DestinationDirectoryList(
            state = state,
            onEvent = onEvent,
            modifier = listModifier,
        )
        if (!state.initialized && state.loading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.loading),
                modifier = Modifier.fillMaxSize(),
            )
        } else if (state.loading && !pullState.isRefreshing) {
            val loadingLabel = stringResource(R.string.loading)
            LinearProgressIndicator(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .semantics { contentDescription = loadingLabel },
            )
        }
        PullToRefreshContainer(
            state = pullState,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .pullToRefreshIndicatorVisibility(pullState),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DestinationRefreshEffects(
    state: RemoteDestinationUiState,
    pullState: PullToRefreshState,
    onEvent: (RemoteDestinationEvent) -> Unit,
) {
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing && !state.loading) {
            onEvent(RemoteDestinationEvent.Refresh)
        }
    }
    LaunchedEffect(state.loading) {
        if (!state.loading && pullState.isRefreshing) {
            pullState.endRefresh()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DestinationDirectoryList(
    state: RemoteDestinationUiState,
    onEvent: (RemoteDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding =
            PaddingValues(
                start = RoundSyncSpacing.PageHorizontal,
                end = RoundSyncSpacing.PageHorizontal,
                bottom = 16.dp,
            ),
    ) {
        if (state.initialized) {
            if (state.items.isEmpty()) {
                item(key = "empty") {
                    DestinationEmptyState(
                        modifier = Modifier.fillParentMaxSize(),
                    )
                }
            } else {
                itemsIndexed(
                    items = state.items,
                    key = { _, item -> "${item.remote?.name}:${item.path.trimEnd('/')}" },
                ) { _, item ->
                    DestinationRow(
                        item = item,
                        onEvent = onEvent,
                        modifier = Modifier.animateItemPlacement(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationRow(
    item: FileItem,
    onEvent: (RemoteDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val openFolderLabel = stringResource(R.string.a11y_open_folder)
    val clickModifier =
        if (item.isDir) {
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = openFolderLabel,
            ) {
                onEvent(RemoteDestinationEvent.DirectoryClicked(item.path))
            }
        } else {
            Modifier.semantics(mergeDescendants = true) { disabled() }
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (item.isDir) 1f else 0.5f)
                .then(clickModifier)
                .heightIn(min = 66.dp)
                .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter =
                    painterResource(
                        if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                    ),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(16.dp))
        DestinationRowText(
            item = item,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DestinationRowText(
    item: FileItem,
    modifier: Modifier = Modifier,
) {
    val showModTime = item.remote?.let { it.isDirectoryModifiedTimeSupported() || !item.isDir } ?: true
    Column(modifier = modifier) {
        DestinationMiddleEllipsizedText(
            text = item.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showModTime) {
                Text(
                    text = item.humanReadableModTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!item.isDir) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.interpunct),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.humanReadableSize,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DestinationMiddleEllipsizedText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val layoutDirection = LocalLayoutDirection.current
    BoxWithConstraints(modifier = modifier) {
        val maxWidth = constraints.maxWidth
        val displayText =
            remember(text, style, maxWidth, layoutDirection) {
                if (maxWidth == Constraints.Infinity) {
                    text
                } else {
                    val fullWidth =
                        textMeasurer
                            .measure(
                                text = text,
                                style = style,
                                maxLines = 1,
                                softWrap = false,
                                layoutDirection = layoutDirection,
                            ).size.width
                    if (fullWidth <= maxWidth) {
                        text
                    } else {
                        destinationTruncateMiddle(text, style, maxWidth, layoutDirection, textMeasurer)
                    }
                }
            }
        val accessibleText = RemoteDestinationLogic.accessibleText(text, displayText)
        Text(
            text = displayText,
            modifier =
                if (accessibleText != null) {
                    Modifier.clearAndSetSemantics { contentDescription = accessibleText }
                } else {
                    Modifier
                },
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

private fun destinationTruncateMiddle(
    text: String,
    style: TextStyle,
    maxWidth: Int,
    layoutDirection: LayoutDirection,
    textMeasurer: TextMeasurer,
): String {
    val ellipsis = "…"
    val ellipsisWidth =
        textMeasurer
            .measure(ellipsis, style, maxLines = 1, softWrap = false, layoutDirection = layoutDirection)
            .size.width
    if (ellipsisWidth > maxWidth) return ellipsis
    var low = 0
    var high = text.length
    var best = ellipsis
    while (low <= high) {
        val kept = (low + high) / 2
        val prefix = (kept + 1) / 2
        val suffix = kept - prefix
        val candidate = text.take(prefix) + ellipsis + text.takeLast(suffix)
        val fits =
            textMeasurer
                .measure(candidate, style, maxLines = 1, softWrap = false, layoutDirection = layoutDirection)
                .size.width <= maxWidth
        if (fits) {
            best = candidate
            low = kept + 1
        } else {
            high = kept - 1
        }
    }
    return best
}

@Composable
private fun DestinationEmptyState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.empty_folder),
            iconRes = R.drawable.ic_folder_open,
        )
    }
}
