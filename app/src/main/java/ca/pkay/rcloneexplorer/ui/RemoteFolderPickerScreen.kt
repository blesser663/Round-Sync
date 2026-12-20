@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncFab
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.util.FLog
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.FileAccessError

private const val TAG = "RemoteFolderPickerScreen"

internal sealed interface RemoteFolderPickerEvent {
    data class ItemClicked(
        val item: FileItem,
        val position: Int,
    ) : RemoteFolderPickerEvent

    data class ItemLongClicked(
        val item: FileItem,
    ) : RemoteFolderPickerEvent

    data object Confirm : RemoteFolderPickerEvent

    data class BreadcrumbClicked(
        val path: String,
    ) : RemoteFolderPickerEvent

    data object Refresh : RemoteFolderPickerEvent

    data object ClearSearch : RemoteFolderPickerEvent
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteFolderPickerScreen(
    state: RemoteFolderPickerViewModel.UiState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    modifier: Modifier = Modifier,
    fallbackBreadcrumb: RemoteFolderPickerBreadcrumb? = null,
) {
    val listState = rememberLazyListState()
    val scrollToken = state.scrollToken
    val scrollPosition = state.scrollPosition
    LaunchedEffect(scrollToken) {
        if (scrollPosition != null && scrollPosition >= 0) {
            listState.scrollToItem(scrollPosition)
        }
    }
    val pullState = rememberPullToRefreshState()
    RemotePickerRefreshEffects(
        state = state,
        pullState = pullState,
        onEvent = onEvent,
    )
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        val breadcrumbs = state.breadcrumbs.ifEmpty { listOfNotNull(fallbackBreadcrumb) }
        Column(modifier = Modifier.fillMaxSize()) {
            RoundSyncBreadcrumbRow(
                crumbs = breadcrumbs.map { RoundSyncBreadcrumb(it.title, it.path) },
                currentPath = state.currentPath,
                onCrumbClick = { path ->
                    onEvent(RemoteFolderPickerEvent.BreadcrumbClicked(path))
                },
            )
            RemotePickerContent(
                state = state,
                listState = listState,
                pullState = pullState,
                onEvent = onEvent,
                thumbnailParamsProvider = thumbnailParamsProvider,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.RemotePickerContent(
    state: RemoteFolderPickerViewModel.UiState,
    listState: LazyListState,
    pullState: PullToRefreshState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .nestedScroll(pullState.nestedScrollConnection),
    ) {
        RemotePickerList(
            state = state,
            listState = listState,
            onEvent = onEvent,
            thumbnailParamsProvider = thumbnailParamsProvider,
        )
        val initialLoad = !state.initialized || state.items.isEmpty()
        val fullScreenLoading = initialLoad && state.loading && !pullState.isRefreshing
        val inlineLoading = (state.loading || state.creatingFolder) && !pullState.isRefreshing
        if (fullScreenLoading) {
            RoundSyncLoadingState(
                label = stringResource(R.string.loading),
                modifier = Modifier.fillMaxSize(),
            )
        } else if (inlineLoading) {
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
        RemotePickerConfirmBar(state = state, onEvent = onEvent)
    }
}

@Composable
private fun BoxScope.RemotePickerConfirmBar(
    state: RemoteFolderPickerViewModel.UiState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
) {
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 720
    Box(
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .then(
                    if (isTablet) {
                        Modifier.widthIn(max = 600.dp).fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth()
                    },
                ).padding(16.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        RemotePickerConfirmButton(
            onConfirm = { onEvent(RemoteFolderPickerEvent.Confirm) },
            enabled = state.initialized && !state.loading && !state.directoryError,
        )
    }
}

@Composable
private fun RemotePickerList(
    state: RemoteFolderPickerViewModel.UiState,
    listState: LazyListState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 720
    Box(modifier = Modifier.fillMaxSize()) {
        val listModifier =
            if (isTablet) {
                Modifier
                    .align(Alignment.TopCenter)
                    .width(600.dp)
                    .fillMaxHeight()
            } else {
                Modifier.fillMaxSize()
            }
        when {
            !state.initialized -> {
                // The loading overlay handles progress before the first result.
            }

            state.directoryError || state.items.isEmpty() -> {
                RemotePickerStateContent(
                    state = state,
                    listModifier = listModifier,
                    onEvent = onEvent,
                )
            }

            else -> {
                RemotePickerItems(
                    state = state,
                    listState = listState,
                    listModifier = listModifier,
                    onEvent = onEvent,
                    thumbnailParamsProvider = thumbnailParamsProvider,
                )
            }
        }
    }
}

@Composable
private fun RemotePickerStateContent(
    state: RemoteFolderPickerViewModel.UiState,
    listModifier: Modifier,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
) {
    Box(
        modifier =
            listModifier
                .padding(horizontal = RoundSyncSpacing.PageHorizontal),
        contentAlignment = Alignment.Center,
    ) {
        if (state.directoryError) {
            RemotePickerErrorState(
                onRetry = { onEvent(RemoteFolderPickerEvent.Refresh) },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            RemotePickerEmptyState(
                searchMode = state.searchMode,
                searchQuery = state.searchString,
                onEvent = onEvent,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun RemotePickerItems(
    state: RemoteFolderPickerViewModel.UiState,
    listState: LazyListState,
    listModifier: Modifier,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    LazyColumn(
        state = listState,
        modifier = listModifier,
        contentPadding =
            PaddingValues(
                start = RoundSyncSpacing.PageHorizontal,
                end = RoundSyncSpacing.PageHorizontal,
                bottom = 88.dp,
            ),
    ) {
        itemsIndexed(
            items = state.items,
            key = { _, item -> "${item.remote?.name}:${item.path}" },
        ) { index, item ->
            Column(modifier = Modifier.fillMaxWidth()) {
                RemotePickerRow(
                    item = item,
                    state = state,
                    position = index,
                    onEvent = onEvent,
                    thumbnailParamsProvider = thumbnailParamsProvider,
                )
                if (index != state.items.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = RoundSyncSpacing.CardHorizontal),
                        color = RoundSyncTokens.colors.border.copy(alpha = 0.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RemotePickerConfirmButton(
    onConfirm: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    RoundSyncFab(
        onClick = { if (enabled) onConfirm() },
        contentDescription = stringResource(R.string.select),
        iconRes = R.drawable.ic_check,
        enabled = enabled,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemotePickerRefreshEffects(
    state: RemoteFolderPickerViewModel.UiState,
    pullState: PullToRefreshState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
) {
    val refreshActive = state.loading || state.creatingFolder
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing && !refreshActive) {
            onEvent(RemoteFolderPickerEvent.Refresh)
        }
    }
    LaunchedEffect(refreshActive) {
        if (!refreshActive && pullState.isRefreshing) {
            pullState.endRefresh()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemotePickerRow(
    item: FileItem,
    state: RemoteFolderPickerViewModel.UiState,
    position: Int,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val isSelected = state.selectedItems.contains(item)
    val background =
        if (isSelected) {
            Modifier.background(RoundSyncTokens.colors.softAccent)
        } else {
            Modifier
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(background)
                .combinedClickable(
                    onClick = { onEvent(RemoteFolderPickerEvent.ItemClicked(item, position)) },
                    onLongClick = { onEvent(RemoteFolderPickerEvent.ItemLongClicked(item)) },
                    role = Role.Button,
                ).then(
                    Modifier.remotePickerRowSemantics(
                        selectionMode = state.hasSelection,
                        isSelected = isSelected,
                    ),
                ).heightIn(min = 64.dp)
                .padding(horizontal = RoundSyncSpacing.CardHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemotePickerIconTile(
            item = item,
            state = state,
            thumbnailParamsProvider = thumbnailParamsProvider,
        )
        Spacer(Modifier.width(RoundSyncSpacing.Medium))
        RemotePickerRowText(
            item = item,
            wrapFileNames = state.wrapFileNames,
            modifier = Modifier.weight(1f),
        )
        RemotePickerRowTrailing(
            isSelected = isSelected,
            showChevron = item.isDir && !state.hasSelection,
        )
    }
}

@Composable
private fun RemotePickerIconTile(
    item: FileItem,
    state: RemoteFolderPickerViewModel.UiState,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val tileColor =
        if (item.isDir) {
            RoundSyncTokens.colors.softAccent
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    Box(
        modifier =
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tileColor),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            RemotePickerIcon(
                item = item,
                thumbnailsVisible = state.thumbnailsVisible,
                thumbnailSizeLimit = state.thumbnailSizeLimit,
                thumbnailParamsProvider = thumbnailParamsProvider,
            )
        }
    }
}

@Composable
private fun RemotePickerRowTrailing(
    isSelected: Boolean,
    showChevron: Boolean,
) {
    if (isSelected) {
        Spacer(Modifier.width(RoundSyncSpacing.Small))
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
    } else if (showChevron) {
        Spacer(Modifier.width(RoundSyncSpacing.Small))
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            tint = RoundSyncTokens.colors.secondaryText,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun RemotePickerRowText(
    item: FileItem,
    wrapFileNames: Boolean,
    modifier: Modifier = Modifier,
) {
    val remote = item.remote
    val showModTime = remote?.let { it.isDirectoryModifiedTimeSupported() || !item.isDir } ?: true
    Column(modifier = modifier) {
        if (wrapFileNames) {
            MiddleEllipsizedText(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        } else {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showModTime) {
                Text(
                    text = item.humanReadableModTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!item.isDir) {
                if (showModTime) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.interpunct),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                }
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
internal fun MiddleEllipsizedText(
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
                        truncateMiddle(text, style, maxWidth, layoutDirection, textMeasurer)
                    }
                }
            }
        Text(
            text = displayText,
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier =
                if (displayText != text) {
                    Modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }
                } else {
                    Modifier
                },
        )
    }
}

private fun truncateMiddle(
    text: String,
    style: TextStyle,
    maxWidth: Int,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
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
private fun RemotePickerIcon(
    item: FileItem,
    thumbnailsVisible: Boolean,
    thumbnailSizeLimit: Long,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val context = LocalContext.current
    val remote = item.remote
    val isMedia = item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")
    val loadThumbnail =
        thumbnailsVisible &&
            !item.isDir &&
            remote != null &&
            isMedia &&
            item.size <= thumbnailSizeLimit
    if (loadThumbnail) {
        val signature = "${remote?.name}:${item.path}:${item.modTime}:${item.size}"
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = null
                }
            },
            update = { imageView ->
                if (imageView.tag != signature) {
                    imageView.tag = signature
                    Glide.with(context).clear(imageView)
                    imageView.setImageResource(R.drawable.ic_file)
                    if (remote?.type == RemoteItem.SAFW) {
                        bindSafThumbnail(context, imageView, item)
                    } else {
                        bindServerThumbnail(context, imageView, item, thumbnailParamsProvider)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Icon(
            painter =
                painterResource(
                    if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                ),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

internal fun Modifier.remotePickerRowSemantics(
    selectionMode: Boolean,
    isSelected: Boolean,
): Modifier =
    if (selectionMode) {
        semantics(mergeDescendants = true) { selected = isSelected }
    } else {
        this
    }

private fun bindSafThumbnail(
    context: Context,
    imageView: ImageView,
    item: FileItem,
) {
    try {
        val contentUri = SafAccessProvider.getDirectServer(context).getDocumentUri("/" + item.path)
        Glide
            .with(context)
            .load(contentUri)
            .apply(thumbnailOptions(item))
            .thumbnail(0.1f)
            .into(imageView)
    } catch (e: FileAccessError) {
        FLog.e(TAG, "bindSafThumbnail: SAF error", e)
        imageView.setImageResource(R.drawable.ic_file)
    }
}

private fun bindServerThumbnail(
    context: Context,
    imageView: ImageView,
    item: FileItem,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val serverParams = thumbnailParamsProvider()
    val hiddenPath = serverParams[0]
    val serverPort = serverParams[1].toInt()
    val url = "http://127.0.0.1:$serverPort/$hiddenPath/${item.path}"
    Glide
        .with(context)
        .load(GlideUrl(url))
        .apply(thumbnailOptions(item))
        .thumbnail(0.1f)
        .into(imageView)
}

private fun thumbnailOptions(item: FileItem): RequestOptions =
    RequestOptions()
        .signature(ObjectKey(listOf(item.remote?.name, item.path, item.modTime, item.size)))
        .centerCrop()
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .placeholder(R.drawable.ic_file)

@Composable
private fun RemotePickerEmptyState(
    searchMode: Boolean,
    searchQuery: String?,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeQuery = searchQuery?.takeIf { it.isNotEmpty() }
    val title =
        when {
            !searchMode -> {
                stringResource(R.string.empty_folder)
            }

            activeQuery != null -> {
                stringResource(R.string.explorer_no_search_results_for_query, activeQuery)
            }

            else -> {
                stringResource(R.string.no_search_results)
            }
        }
    val emptyTag =
        explorerResourceTag(
            if (searchMode) R.id.no_search_results_view else R.id.empty_folder_view,
        )
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .testTag(emptyTag),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = title,
            description =
                stringResource(
                    if (searchMode) {
                        R.string.explorer_no_search_results_hint
                    } else {
                        R.string.explorer_empty_folder_hint
                    },
                ),
            iconRes = if (searchMode) R.drawable.ic_search else R.drawable.ic_folder_open,
            action =
                if (searchMode) {
                    {
                        RoundSyncButton(
                            text = stringResource(R.string.explorer_clear_search_action),
                            iconRes = R.drawable.ic_close,
                            onClick = { onEvent(RemoteFolderPickerEvent.ClearSearch) },
                        )
                    }
                } else {
                    null
                },
        )
    }
}

@Composable
private fun RemotePickerErrorState(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = stringResource(R.string.error_getting_dir_content),
            iconRes = R.drawable.ic_folder_open,
            action = {
                RoundSyncButton(
                    text = stringResource(R.string.retry_failed_sync),
                    onClick = onRetry,
                )
            },
        )
    }
}
