package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun ShareDestinationScreen(
    state: ShareDestinationUiState,
    onEvent: (ShareDestinationEvent) -> Unit,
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
                RoundSyncBreadcrumbRow(
                    crumbs = state.breadcrumbs.map { RoundSyncBreadcrumb(it.title, it.path) },
                    currentPath = state.currentPath,
                    onCrumbClick = { path ->
                        onEvent(ShareDestinationEvent.BreadcrumbClicked(path))
                    },
                )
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
                        onNewFolder = { onEvent(ShareDestinationEvent.NewFolder) },
                        onCancel = { onEvent(ShareDestinationEvent.Cancel) },
                        onSelect = { onEvent(ShareDestinationEvent.Confirm) },
                        modifier = Modifier.widthIn(max = 600.dp),
                    )
                }
            },
        ) { padding ->
            ShareDestinationContent(
                state = state,
                onEvent = onEvent,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareDestinationContent(
    state: ShareDestinationUiState,
    onEvent: (ShareDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pullState = rememberPullToRefreshState()
    ShareRefreshEffects(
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
                    .width(600.dp)
                    .fillMaxHeight()
            } else {
                Modifier.fillMaxSize()
            }
        ShareDirectoryList(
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
private fun ShareRefreshEffects(
    state: ShareDestinationUiState,
    pullState: PullToRefreshState,
    onEvent: (ShareDestinationEvent) -> Unit,
) {
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing && !state.loading) {
            onEvent(ShareDestinationEvent.Refresh)
        }
    }
    LaunchedEffect(state.loading) {
        if (!state.loading && pullState.isRefreshing) {
            pullState.endRefresh()
        }
    }
}

@Composable
private fun ShareDirectoryList(
    state: ShareDestinationUiState,
    onEvent: (ShareDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = remember(state.currentPath) { LazyListState() }
    LazyColumn(
        modifier = modifier,
        state = listState,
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
                    ShareEmptyState(modifier = Modifier.fillParentMaxSize())
                }
            } else {
                itemsIndexed(
                    items = state.items,
                    key = { _, item -> "${item.remote?.name}:${item.path.trimEnd('/')}" },
                ) { _, item ->
                    ShareDestinationRow(
                        item = item,
                        onEvent = onEvent,
                    )
                }
            }
        }
    }
}

internal fun Modifier.shareDestinationRowSemantics(
    isDirectory: Boolean,
    openFolderLabel: String,
    onOpenFolder: () -> Unit,
    clickableFactory: (String, () -> Unit) -> Modifier = { label, onClick ->
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = label,
            onClick = onClick,
        )
    },
): Modifier =
    if (isDirectory) {
        this.then(clickableFactory(openFolderLabel, onOpenFolder))
    } else {
        this.semantics(mergeDescendants = true) { disabled() }
    }

@Composable
private fun ShareDestinationRow(
    item: FileItem,
    onEvent: (ShareDestinationEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val openFolderLabel = stringResource(R.string.a11y_open_folder)
    val clickModifier =
        Modifier.shareDestinationRowSemantics(
            isDirectory = item.isDir,
            openFolderLabel = openFolderLabel,
            onOpenFolder = { onEvent(ShareDestinationEvent.DirectoryClicked(item.path)) },
        )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (item.isDir) 1f else 0.5f)
                .then(clickModifier)
                .heightIn(min = RoundSyncSpacing.ListRowMinHeight)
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
        ShareDestinationRowText(
            item = item,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ShareDestinationRowText(
    item: FileItem,
    modifier: Modifier = Modifier,
) {
    val showModTime = item.remote?.let { it.isDirectoryModifiedTimeSupported() || !item.isDir } ?: true
    Column(modifier = modifier) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
private fun ShareEmptyState(modifier: Modifier = Modifier) {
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
