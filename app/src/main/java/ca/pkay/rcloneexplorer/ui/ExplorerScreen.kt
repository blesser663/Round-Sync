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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R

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
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxHeight()
                            .widthIn(max = 720.dp)
                            .fillMaxWidth(),
                ) {
                    key(state.currentPath) {
                        val listState = rememberLazyListState()
                        val scrollToken = state.scrollToken
                        val scrollPosition = state.scrollPosition
                        val scrollOffset = state.scrollOffset
                        LaunchedEffect(scrollToken) {
                            if (scrollPosition != null && scrollPosition >= 0) {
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
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }

                            ExplorerBodyState.CONTENT -> {
                                ExplorerList(
                                    state = state,
                                    listState = listState,
                                    onEvent = onEvent,
                                    thumbnailParamsProvider = thumbnailParamsProvider,
                                )
                            }
                        }
                    }
                    when (state.chromeMode) {
                        ExplorerChromeMode.NORMAL -> {
                            Unit
                        }

                        ExplorerChromeMode.SELECTION -> {
                            ExplorerSelectionBar(
                                state = state,
                                onEvent = onEvent,
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }

                        ExplorerChromeMode.MOVE -> {
                            ExplorerMoveBar(
                                onEvent = onEvent,
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }
                    }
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
                    modifier = Modifier.align(Alignment.TopCenter),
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
        if (state.loading) {
            if (!pullState.isRefreshing) pullState.startRefresh()
        } else if (pullState.isRefreshing) {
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
) {
    val palette = LocalExplorerPalette.current
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(20.dp),
            color = palette.surface,
            contentColor = palette.text,
            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.32f)),
            tonalElevation = 0.dp,
        ) {
            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .testTag(explorerResourceTag(R.id.file_explorer_list)),
                contentPadding = PaddingValues(bottom = 104.dp),
            ) {
                itemsIndexed(
                    items = state.items,
                    key = { _, item -> "${item.remote?.name}:${item.path.trimEnd('/')}" },
                ) { index, item ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = palette.border.copy(alpha = 0.18f),
                        )
                    }
                    ExplorerRow(
                        item = item,
                        state = state,
                        position = index,
                        onEvent = onEvent,
                        thumbnailParamsProvider = thumbnailParamsProvider,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplorerLoadingState(modifier: Modifier = Modifier) {
    val palette = LocalExplorerPalette.current
    val loadingLabel = stringResource(R.string.loading)
    Box(
        modifier =
            modifier
                .padding(24.dp)
                .testTag(explorerResourceTag(R.id.explorer_loading)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier =
                    Modifier
                        .size(44.dp)
                        .semantics { contentDescription = loadingLabel },
                color = palette.accent,
                trackColor = palette.soft,
                strokeWidth = 3.dp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = loadingLabel,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = palette.secondary,
            )
        }
    }
}

@Composable
private fun ExplorerEmptyState(
    searchMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    val emptyTag =
        explorerResourceTag(
            if (searchMode) R.id.no_search_results_view else R.id.empty_folder_view,
        )
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(emptyTag)
                .semantics(mergeDescendants = true) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(108.dp)
                        .clip(CircleShape)
                        .background(palette.soft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter =
                        painterResource(
                            if (searchMode) R.drawable.ic_search else R.drawable.ic_folder_open,
                        ),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(48.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text =
                    stringResource(
                        if (searchMode) R.string.no_search_results else R.string.empty_folder,
                    ),
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                color = palette.text,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExplorerRow(
    item: FileItem,
    state: ExplorerUiState,
    position: Int,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val palette = LocalExplorerPalette.current
    val presentation = explorerRowPresentation(item, state)
    val fileTag = explorerResourceTag(R.id.file_name)
    val selectionBackground by animateColorAsState(
        targetValue =
            if (presentation.selectionMode && presentation.selected) {
                palette.soft
            } else {
                Color.Transparent
            },
        label = "explorerRowSelection",
    )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(selectionBackground)
                .alpha(presentation.alpha)
                .combinedClickable(
                    enabled = presentation.enabled,
                    onClick = { onEvent(ExplorerEvent.ItemClicked(item, position)) },
                    onLongClick =
                        if (!state.moveMode) {
                            {
                                onEvent(ExplorerEvent.ItemLongClicked(item))
                            }
                        } else {
                            null
                        },
                    role = Role.Button,
                ).semantics(mergeDescendants = true) {
                    if (presentation.selectionMode) selected = presentation.selected
                    if (!presentation.enabled) disabled()
                    contentDescription = presentation.contentDescription
                }.heightIn(min = 68.dp)
                .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExplorerRowIcon(
            item = item,
            moveMode = state.moveMode,
            presentation = presentation,
            onEvent = onEvent,
            thumbnailParamsProvider = thumbnailParamsProvider,
        )
        Spacer(Modifier.width(6.dp))
        ExplorerRowText(
            item = item,
            wrapFileNames = presentation.wrapFileName,
            showModTime = presentation.showModTime,
            fileTag = fileTag,
            modifier = Modifier.weight(1f),
        )
        if (item.isDir && presentation.showOptions) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_right),
                contentDescription = null,
                tint = palette.secondary,
                modifier = Modifier.size(18.dp),
            )
        }
        if (presentation.showOptions) {
            IconButton(
                onClick = { onEvent(ExplorerEvent.ItemOptionsClicked(item)) },
                modifier =
                    Modifier
                        .size(48.dp)
                        .testTag(explorerResourceTag(R.id.file_options)),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.file_options_content_description),
                    tint = palette.secondary,
                )
            }
        } else {
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun ExplorerRowText(
    item: FileItem,
    wrapFileNames: Boolean,
    showModTime: Boolean,
    fileTag: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalExplorerPalette.current
    Column(modifier = modifier) {
        val fileModifier =
            Modifier
                .testTag(fileTag)
                .semantics(mergeDescendants = true) { }
        if (wrapFileNames) {
            MiddleEllipsizedText(
                text = item.name,
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                color = palette.text,
                modifier = fileModifier,
            )
        } else {
            Text(
                text = item.name,
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                color = palette.text,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                modifier = fileModifier,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clearAndSetSemantics { },
        ) {
            if (showModTime) {
                Text(
                    text = item.humanReadableModTime,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )
            }
            if (!item.isDir) {
                if (showModTime) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.interpunct),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = palette.secondary,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = item.humanReadableSize,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )
            }
        }
    }
}

@Composable
private fun ExplorerRowIcon(
    item: FileItem,
    moveMode: Boolean,
    presentation: ExplorerRowPresentation,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val palette = LocalExplorerPalette.current
    val iconTag = explorerResourceTag(if (item.isDir) R.id.dir_icon else R.id.file_icon)
    val iconDescription = stringResource(R.string.file_icon)
    val iconBackground =
        if (item.isDir) {
            palette.soft
        } else {
            palette.disabled.copy(alpha = 0.45f)
        }
    val iconTint = if (item.isDir) palette.accent else palette.secondary
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .testTag(iconTag)
                .clickable(
                    enabled = !moveMode,
                    onClick = { onEvent(ExplorerEvent.ItemIconClicked(item)) },
                    role = Role.Button,
                ).semantics { contentDescription = iconDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBackground),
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
