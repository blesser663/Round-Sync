@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "LongParameterList",
    "CyclomaticComplexMethod",
)

package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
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
import androidx.compose.ui.viewinterop.AndroidView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FLog
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.FileAccessError

private const val TAG = "ExplorerScreen"

/**
 * Compose explorer file list backed by the immutable [ExplorerUiState].
 * The fragment keeps ownership of chrome, swipe refresh, storage access and
 * side effects; this screen only renders state and dispatches [ExplorerEvent]s.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ExplorerScreen(
    state: ExplorerUiState,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    modifier: Modifier = Modifier,
    onAtTopChanged: (Boolean) -> Unit = {},
) {
    val bodyState = explorerBodyState(state)
    if (bodyState != ExplorerBodyState.CONTENT) {
        LaunchedEffect(bodyState) { onAtTopChanged(true) }
    }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .semantics { testTagsAsResourceId = true },
    ) {
        key(state.currentPath) {
            val listState = rememberLazyListState()
            val isAtTop by remember(listState) {
                derivedStateOf {
                    listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                }
            }
            LaunchedEffect(bodyState, listState, isAtTop) {
                if (bodyState == ExplorerBodyState.CONTENT) {
                    onAtTopChanged(isAtTop)
                }
            }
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
                    Box(modifier = Modifier.fillMaxSize()) {
                        ExplorerLoadingState(modifier = Modifier.align(Alignment.Center))
                    }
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
    }
}

@Composable
private fun ExplorerList(
    state: ExplorerUiState,
    listState: LazyListState,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 720
    val listModifier =
        if (isTablet) {
            Modifier
                .fillMaxHeight()
                .width(600.dp)
        } else {
            Modifier.fillMaxSize()
        }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier =
                listModifier
                    .testTag(explorerResourceTag(R.id.file_explorer_list)),
            contentPadding = PaddingValues(bottom = 54.dp),
        ) {
            itemsIndexed(
                items = state.items,
                key = { _, item -> "${item.remote?.name}:${item.path.trimEnd('/')}" },
            ) { index, item ->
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

@Composable
private fun ExplorerLoadingState(modifier: Modifier = Modifier) {
    val loadingLabel = stringResource(R.string.loading)
    Box(
        modifier =
            modifier
                .padding(24.dp)
                .testTag(explorerResourceTag(R.id.explorer_loading)),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics { contentDescription = loadingLabel },
        )
    }
}

@Composable
private fun ExplorerEmptyState(
    searchMode: Boolean,
    modifier: Modifier = Modifier,
) {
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
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(140.dp),
                )
                Icon(
                    painter =
                        painterResource(
                            if (searchMode) R.drawable.ic_search else R.drawable.ic_folder_open,
                        ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(80.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text =
                    stringResource(
                        if (searchMode) R.string.no_search_results else R.string.empty_folder,
                    ),
                style = MaterialTheme.typography.titleMedium,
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
    val presentation = explorerRowPresentation(item, state)
    val selectedColor = colorResource(R.color.selectedItem)
    val fileTag = explorerResourceTag(R.id.file_name)
    val background =
        if (presentation.selectionMode && presentation.selected) {
            Modifier.background(selectedColor)
        } else {
            Modifier
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(background)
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
                }.heightIn(min = 72.dp)
                .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExplorerRowIcon(
            item = item,
            moveMode = state.moveMode,
            presentation = presentation,
            onEvent = onEvent,
            thumbnailParamsProvider = thumbnailParamsProvider,
        )
        Spacer(Modifier.width(4.dp))
        ExplorerRowText(
            item = item,
            wrapFileNames = presentation.wrapFileName,
            showModTime = presentation.showModTime,
            fileTag = fileTag,
            modifier = Modifier.weight(1f),
        )
        if (presentation.showOptions) {
            var menuExpanded by remember(item.path) { mutableStateOf(false) }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier =
                        Modifier
                            .size(48.dp)
                            .testTag(explorerResourceTag(R.id.file_options)),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.file_options_content_description),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    explorerFileMenuOptions(item, item.remote).forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.labelRes)) },
                            onClick = {
                                menuExpanded = false
                                onEvent(option.event)
                            },
                        )
                    }
                }
            }
        } else {
            Spacer(Modifier.size(48.dp))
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
    Column(modifier = modifier) {
        val fileModifier =
            Modifier
                .testTag(fileTag)
                .semantics(mergeDescendants = true) { }
        if (wrapFileNames) {
            MiddleEllipsizedText(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = fileModifier,
            )
        } else {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                modifier = fileModifier,
            )
        }
        // The row exposes a combined label; keep the visible metadata out of the
        // merged row text so file-name resource nodes stay exactly the file name.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clearAndSetSemantics { },
        ) {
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
private fun ExplorerRowIcon(
    item: FileItem,
    moveMode: Boolean,
    presentation: ExplorerRowPresentation,
    onEvent: (ExplorerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val iconTag = explorerResourceTag(if (item.isDir) R.id.dir_icon else R.id.file_icon)
    val iconDescription = stringResource(R.string.file_icon)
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
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            ExplorerRowIconContent(
                item = item,
                thumbnailEligible = presentation.thumbnailEligible,
                thumbnailSignature = presentation.thumbnailSignature,
                thumbnailParamsProvider = thumbnailParamsProvider,
            )
        }
    }
}

@Composable
private fun ExplorerRowIconContent(
    item: FileItem,
    thumbnailEligible: Boolean,
    thumbnailSignature: String?,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val context = LocalContext.current
    val remote = item.remote
    if (thumbnailEligible && thumbnailSignature != null && remote != null) {
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = null
                }
            },
            update = { imageView ->
                if (imageView.tag != thumbnailSignature) {
                    clearThumbnail(imageView)
                    imageView.tag = thumbnailSignature
                    imageView.setImageResource(R.drawable.ic_file)
                    if (remote.type == RemoteItem.SAFW) {
                        bindSafThumbnail(context, imageView, item)
                    } else {
                        bindServerThumbnail(context, imageView, item, thumbnailParamsProvider)
                    }
                }
            },
            onRelease = { imageView ->
                clearThumbnail(imageView)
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

@Suppress("TooGenericExceptionCaught")
private fun clearThumbnail(imageView: ImageView) {
    imageView.tag = null
    try {
        Glide.with(imageView.context.applicationContext).clear(imageView)
    } catch (e: Exception) {
        FLog.w(TAG, "clearThumbnail: failed to clear thumbnail request", e)
    }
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
        .with(context.applicationContext)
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
private fun explorerResourceTag(id: Int): String {
    val context = LocalContext.current
    return remember(context, id) { resourceTag(context, id) }
}

private fun resourceTag(
    context: Context,
    id: Int,
): String = "${context.packageName}:id/${context.resources.getResourceEntryName(id)}"
