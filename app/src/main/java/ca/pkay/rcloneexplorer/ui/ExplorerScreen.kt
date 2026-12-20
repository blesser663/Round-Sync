@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "LongParameterList",
    "CyclomaticComplexMethod",
)

package ca.pkay.rcloneexplorer.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncEmptyState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.feature.explorer.SortOrder

private val ExplorerContentMaxWidth = 840.dp
private val ExplorerCompactHorizontalPadding = 14.dp
private val ExplorerWideHorizontalPadding = 24.dp
private val ExplorerListBottomPadding = 104.dp
private val ExplorerSelectionListBottomPadding = 208.dp
private val ExplorerMoveListBottomPadding = 144.dp
private const val EXPLORER_BAR_BOTTOM_MARGIN_DP = 24f

@Immutable
private data class ExplorerRowResources(
    val interpunct: String,
    val fileTag: String,
    val directoryIconTag: String,
    val fileIconTag: String,
    val fileIconDescription: String,
    val fileOptionsDescription: String,
)

private class ExplorerScrollRestoreTracker {
    private var lastPath: String? = null
    private var lastToken: Int? = null

    fun shouldRestore(
        path: String,
        scrollToken: Int,
    ): Boolean {
        val pathChanged = lastPath != path
        val tokenChanged = lastToken != scrollToken
        lastPath = path
        lastToken = scrollToken
        // Forward navigation can retain the previous path's scroll request in state;
        // honor it on a new path only when navigation bumped the restore token.
        return !pathChanged || tokenChanged
    }
}

/**
 * Compose explorer file list backed by the immutable [ExplorerUiState].
 * The fragment keeps ownership of activity results, chrome bindings and side effects;
 * this screen renders all explorer-owned UI and dispatches [ExplorerEvent]s.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ExplorerScreen(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    modifier: Modifier = Modifier,
    fabOpen: Boolean = false,
    onFabOpenChanged: (Boolean) -> Unit = {},
    fileMenuRequest: ExplorerFileMenuRequest? = null,
    onDismissFileMenu: () -> Unit = {},
) {
    ExplorerTheme {
        val palette = LocalExplorerPalette.current
        val bodyState = explorerBodyState(state)
        val pullState = rememberPullToRefreshState()
        ExplorerPullRefreshEffects(state, pullState, onEvent)
        val backgroundInteraction = remember { MutableInteractionSource() }
        Box(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(palette.background)
                    .testTag(explorerResourceTag(R.id.background))
                    .clickable(
                        interactionSource = backgroundInteraction,
                        indication = null,
                        onClick = { onEvent(ExplorerEvent.BackgroundClicked) },
                    ).semantics { testTagsAsResourceId = true },
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(pullState.nestedScrollConnection),
            ) {
                BoxWithConstraints(
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxHeight()
                            .widthIn(max = ExplorerContentMaxWidth)
                            .fillMaxWidth(),
                ) {
                    val horizontalPadding =
                        if (maxWidth >= 600.dp) {
                            ExplorerWideHorizontalPadding
                        } else {
                            ExplorerCompactHorizontalPadding
                        }
                    val scrollRestoreTracker = remember { ExplorerScrollRestoreTracker() }
                    key(state.currentPath) {
                        val listState = rememberLazyListState()
                        val scrollToken = state.scrollToken
                        val scrollPosition = state.scrollPosition
                        val scrollOffset = state.scrollOffset
                        LaunchedEffect(scrollToken) {
                            if (scrollRestoreTracker.shouldRestore(state.currentPath, scrollToken) &&
                                scrollPosition != null &&
                                scrollPosition >= 0
                            ) {
                                listState.scrollToItem(scrollPosition, scrollOffset)
                            }
                        }
                        when (bodyState) {
                            ExplorerBodyState.BLANK -> {
                                Unit
                            }

                            ExplorerBodyState.LOADING -> {
                                ExplorerLoadingState(modifier = Modifier.align(Alignment.Center))
                            }

                            ExplorerBodyState.EMPTY_FOLDER,
                            ExplorerBodyState.NO_SEARCH_RESULTS,
                            -> {
                                ExplorerEmptyState(
                                    searchMode = bodyState == ExplorerBodyState.NO_SEARCH_RESULTS,
                                    searchQuery = state.searchString,
                                    onEvent = onEvent,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }

                            ExplorerBodyState.ERROR -> {
                                state.directoryError?.let { error ->
                                    ExplorerErrorState(
                                        error = error,
                                        onEvent = onEvent,
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                }
                            }

                            ExplorerBodyState.CONTENT -> {
                                ExplorerList(
                                    state = state,
                                    listState = listState,
                                    onEvent = onEvent,
                                    thumbnailParamsProvider = thumbnailParamsProvider,
                                    horizontalPadding = horizontalPadding,
                                )
                            }
                        }
                    }
                    ExplorerActionBar(
                        state = state,
                        onEvent = onEvent,
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = horizontalPadding, vertical = 12.dp),
                    )
                    ExplorerFab(
                        normalMode = state.chromeMode == ExplorerChromeMode.NORMAL,
                        fabOpen = fabOpen,
                        onFabOpenChanged = onFabOpenChanged,
                        onEvent = onEvent,
                        modifier = Modifier.align(Alignment.BottomEnd),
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
            if (fileMenuRequest != null) {
                ExplorerFileMenuOverlay(
                    request = fileMenuRequest,
                    onEvent = onEvent,
                    onDismiss = onDismissFileMenu,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExplorerPullRefreshEffects(
    state: ExplorerUiState,
    pullState: PullToRefreshState,
    onEvent: (ExplorerEvent) -> Unit,
) {
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing && !state.loading) {
            onEvent(ExplorerEvent.Refresh)
        }
    }
    LaunchedEffect(state.loading) {
        if (!state.loading && pullState.isRefreshing) {
            pullState.endRefresh()
        }
    }
}

@Composable
private fun ExplorerList(
    state: ExplorerUiState,
    listState: LazyListState,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    horizontalPadding: Dp,
) {
    val palette = LocalExplorerPalette.current
    val rowConfig =
        remember(
            state.hasSelection,
            state.moveMode,
            state.wrapFileNames,
            state.thumbnailsVisible,
            state.thumbnailSizeLimit,
        ) {
            explorerRowConfig(state)
        }
    val rowResources =
        ExplorerRowResources(
            interpunct = stringResource(R.string.interpunct),
            fileTag = explorerResourceTag(R.id.file_name),
            directoryIconTag = explorerResourceTag(R.id.dir_icon),
            fileIconTag = explorerResourceTag(R.id.file_icon),
            fileIconDescription = stringResource(R.string.file_icon),
            fileOptionsDescription = stringResource(R.string.file_options_content_description),
        )
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(start = horizontalPadding, end = horizontalPadding, top = 8.dp),
    ) {
        ExplorerListHeader(
            state = state,
            onEvent = onEvent,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(20.dp),
            color = palette.surface,
            contentColor = palette.text,
            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.22f)),
            tonalElevation = 0.dp,
            shadowElevation = 1.dp,
        ) {
            val fontScale = LocalDensity.current.fontScale
            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .testTag(explorerResourceTag(R.id.file_explorer_list)),
                contentPadding =
                    PaddingValues(
                        top = 4.dp,
                        bottom = explorerListBottomPadding(state.chromeMode, fontScale),
                    ),
            ) {
                itemsIndexed(
                    items = state.items,
                    key = { _, item -> item.listKey },
                ) { index, item ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 64.dp, end = 12.dp),
                            thickness = 1.dp,
                            color = palette.border.copy(alpha = 0.14f),
                        )
                    }
                    ExplorerRow(
                        item = item,
                        isSelected = state.isItemSelected(item),
                        config = rowConfig,
                        position = index,
                        onEvent = onEvent,
                        thumbnailParamsProvider = thumbnailParamsProvider,
                        resources = rowResources,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplorerListHeader(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val count = state.items.size
    val searchQuery = state.searchString?.takeIf { it.isNotEmpty() }
    val countLabel =
        when {
            state.searchMode && searchQuery != null -> {
                pluralStringResource(
                    R.plurals.explorer_search_result_count_for_query,
                    count,
                    count,
                    searchQuery,
                )
            }

            state.searchMode -> {
                pluralStringResource(
                    R.plurals.explorer_search_result_count,
                    count,
                    count,
                )
            }

            else -> {
                pluralStringResource(
                    R.plurals.explorer_item_count,
                    count,
                    count,
                )
            }
        }
    Row(
        modifier = modifier.heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = countLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier =
                Modifier
                    .padding(start = 8.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag(explorerResourceTag(R.id.action_sort))
                    .clickable(role = Role.Button) {
                        onEvent(ExplorerEvent.SortDialogRequested)
                    }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_sort),
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = explorerSortSummary(state.sortOrder),
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun explorerSortSummary(sortOrder: Int): String {
    val fieldRes =
        when (sortOrder) {
            SortOrder.MOD_TIME_ASCENDING,
            SortOrder.MOD_TIME_DESCENDING,
            -> R.string.sort_by_date_modified

            SortOrder.SIZE_ASCENDING,
            SortOrder.SIZE_DESCENDING,
            -> R.string.sort_by_size

            else -> R.string.sort_by_name
        }
    val ascending =
        when (sortOrder) {
            SortOrder.ALPHA_DESCENDING,
            SortOrder.MOD_TIME_DESCENDING,
            SortOrder.SIZE_DESCENDING,
            -> false

            else -> true
        }
    val directionRes =
        if (ascending) R.string.sort_ascending else R.string.sort_descending
    return stringResource(
        R.string.explorer_sort_summary,
        stringResource(fieldRes),
        stringResource(R.string.interpunct),
        stringResource(directionRes),
    )
}

internal fun explorerListBottomPadding(
    mode: ExplorerChromeMode,
    fontScale: Float,
): Dp {
    val scale = fontScale.coerceAtLeast(1f)
    return when (mode) {
        ExplorerChromeMode.NORMAL -> {
            ExplorerListBottomPadding
        }

        ExplorerChromeMode.SELECTION -> {
            val compactHeader = maxOf(48f, 18f * scale)
            val compactAction = maxOf(48f, 13f * scale * 1.35f + 8f)
            val estimated =
                10f + compactHeader + 2f + 2f * compactAction + EXPLORER_BAR_BOTTOM_MARGIN_DP
            maxOf(ExplorerSelectionListBottomPadding, estimated.dp)
        }

        ExplorerChromeMode.MOVE -> {
            val compactSummary = 42f * scale
            val compactAction = maxOf(48f, 19f * scale + 16f)
            val estimated =
                12f + maxOf(48f, compactSummary) + 4f + compactAction + EXPLORER_BAR_BOTTOM_MARGIN_DP
            maxOf(ExplorerMoveListBottomPadding, estimated.dp)
        }
    }
}

@Composable
private fun ExplorerLoadingState(modifier: Modifier = Modifier) {
    RoundSyncLoadingState(
        label = stringResource(R.string.loading),
        modifier =
            modifier
                .fillMaxSize()
                .testTag(explorerResourceTag(R.id.explorer_loading)),
    )
}

@Composable
private fun ExplorerEmptyState(
    searchMode: Boolean,
    searchQuery: String?,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeQuery = searchQuery?.takeIf { it.isNotEmpty() }
    val emptyTag =
        explorerResourceTag(
            if (searchMode) R.id.no_search_results_view else R.id.empty_folder_view,
        )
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
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .testTag(emptyTag)
                .semantics(mergeDescendants = true) { },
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
                            onClick = {
                                if (activeQuery != null) {
                                    onEvent(ExplorerEvent.SearchClearClicked(queryEmpty = false))
                                } else {
                                    onEvent(ExplorerEvent.SearchToggled(queryEmpty = true))
                                }
                            },
                        )
                    }
                } else {
                    null
                },
        )
    }
}

@Composable
private fun ExplorerErrorState(
    error: ExplorerDirectoryError,
    onEvent: (ExplorerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val message =
        stringResource(
            if (error == ExplorerDirectoryError.LOCAL_STORAGE_UNAVAILABLE) {
                R.string.local_storage_unavailable
            } else {
                R.string.error_getting_dir_content
            },
        )
    val retryLabel = stringResource(R.string.retry_failed_sync)
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .testTag(explorerResourceTag(R.id.explorer_error)),
        contentAlignment = Alignment.Center,
    ) {
        RoundSyncEmptyState(
            title = message,
            iconRes = R.drawable.ic_folder_open,
            action = {
                RoundSyncButton(
                    text = retryLabel,
                    iconRes = R.drawable.ic_refresh,
                    onClick = { onEvent(ExplorerEvent.Refresh) },
                )
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExplorerRow(
    item: FileItem,
    isSelected: Boolean,
    config: ExplorerRowConfig,
    position: Int,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    resources: ExplorerRowResources,
) {
    val palette = LocalExplorerPalette.current
    val presentation = explorerRowPresentation(item, isSelected, config)
    val rowSelected = presentation.selectionMode && presentation.selected
    val selectionBackground by animateColorAsState(
        targetValue = if (rowSelected) palette.soft else Color.Transparent,
        label = "explorerRowSelection",
    )
    val onRowClick = { onEvent(ExplorerEvent.ItemClicked(item, position)) }
    val onRowLongClick = { onEvent(ExplorerEvent.ItemLongClicked(item)) }
    val onOptionsClick = { onEvent(ExplorerEvent.ItemOptionsClicked(item)) }
    val onIconClick = { onEvent(ExplorerEvent.ItemIconClicked(item)) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(selectionBackground)
                .alpha(presentation.alpha)
                .combinedClickable(
                    enabled = presentation.enabled,
                    onClick = onRowClick,
                    onLongClick = if (!config.moveMode) onRowLongClick else null,
                    role = Role.Button,
                ).semantics(mergeDescendants = true) {
                    if (presentation.selectionMode) selected = presentation.selected
                    if (!presentation.enabled) disabled()
                    contentDescription = presentation.contentDescription
                }.heightIn(min = 66.dp)
                .padding(start = 2.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExplorerRowIcon(
            item = item,
            moveMode = config.moveMode,
            presentation = presentation,
            onClick = onIconClick,
            thumbnailParamsProvider = thumbnailParamsProvider,
            resources = resources,
        )
        Spacer(Modifier.width(8.dp))
        ExplorerRowText(
            item = item,
            wrapFileNames = presentation.wrapFileName,
            showModTime = presentation.showModTime,
            fileTag = resources.fileTag,
            selected = rowSelected,
            interpunct = resources.interpunct,
            modifier = Modifier.weight(1f),
        )
        if (presentation.selectionMode) {
            ExplorerSelectionIndicator(selected = presentation.selected)
        } else if (presentation.showOptions) {
            IconButton(
                onClick = onOptionsClick,
                modifier =
                    Modifier
                        .size(48.dp)
                        .testTag(explorerResourceTag(R.id.file_options)),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = resources.fileOptionsDescription,
                    tint = palette.secondary,
                )
            }
        } else {
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun ExplorerSelectionIndicator(selected: Boolean) {
    val palette = LocalExplorerPalette.current
    Box(
        modifier = Modifier.size(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .then(
                        if (selected) {
                            Modifier.background(palette.accent)
                        } else {
                            Modifier.border(
                                width = 1.5.dp,
                                color = palette.border.copy(alpha = 0.7f),
                                shape = CircleShape,
                            )
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ExplorerRowText(
    item: FileItem,
    wrapFileNames: Boolean,
    showModTime: Boolean,
    fileTag: String,
    selected: Boolean,
    interpunct: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val titleStyle =
        MaterialTheme.typography.bodyLarge.copy(
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    val titleColor = if (selected) palette.accent else palette.text
    Column(modifier = modifier) {
        val fileModifier =
            Modifier
                .testTag(fileTag)
                .semantics(mergeDescendants = true) { }
        if (wrapFileNames) {
            MiddleEllipsizedText(
                text = item.name,
                style = titleStyle,
                color = titleColor,
                modifier = fileModifier,
            )
        } else {
            Text(
                text = item.name,
                style = titleStyle,
                color = titleColor,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                modifier = fileModifier,
            )
        }
        val metadata =
            buildList {
                if (showModTime) {
                    add(item.humanReadableModTime)
                }
                if (!item.isDir) {
                    if (showModTime) {
                        add(interpunct)
                    }
                    add(item.humanReadableSize)
                }
            }.joinToString(" ")
        if (metadata.isNotEmpty()) {
            Text(
                text = metadata,
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondary,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

@Composable
private fun ExplorerRowIcon(
    item: FileItem,
    moveMode: Boolean,
    presentation: ExplorerRowPresentation,
    onClick: () -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    resources: ExplorerRowResources,
) {
    val palette = LocalExplorerPalette.current
    val iconTag = if (item.isDir) resources.directoryIconTag else resources.fileIconTag
    val iconBackground =
        if (item.isDir) {
            palette.soft
        } else {
            palette.fileIconTile
        }
    val iconTint = if (item.isDir) palette.accent else palette.secondary
    val tileShape = RoundedCornerShape(12.dp)
    val selectedInSelectionMode = presentation.selectionMode && presentation.selected
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .testTag(iconTag)
                .clickable(
                    enabled = !moveMode,
                    onClick = onClick,
                    role = Role.Button,
                ).semantics { contentDescription = resources.fileIconDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(tileShape)
                    .background(iconBackground)
                    .then(
                        if (selectedInSelectionMode) {
                            Modifier.border(
                                width = 1.5.dp,
                                color = palette.accent.copy(alpha = 0.45f),
                                shape = tileShape,
                            )
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.size(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                ExplorerRowIconContent(
                    item = item,
                    thumbnailEligible = presentation.thumbnailEligible,
                    thumbnailSignature = presentation.thumbnailSignature,
                    thumbnailParamsProvider = thumbnailParamsProvider,
                    iconTint = iconTint,
                )
            }
        }
    }
}
