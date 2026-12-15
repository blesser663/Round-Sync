@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteFolderPickerViewModel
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

    data class ItemLongClicked(val item: FileItem) : RemoteFolderPickerEvent

    data object Confirm : RemoteFolderPickerEvent
}

@Composable
internal fun RemoteFolderPickerScreen(
    state: RemoteFolderPickerViewModel.UiState,
    onEvent: (RemoteFolderPickerEvent) -> Unit,
    thumbnailParamsProvider: () -> Array<String>,
    modifier: Modifier = Modifier,
    onAtTopChanged: (Boolean) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val isAtTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
    }
    LaunchedEffect(isAtTop) {
        onAtTopChanged(isAtTop)
    }
    val scrollToken = state.scrollToken
    val scrollPosition = state.scrollPosition
    LaunchedEffect(scrollToken) {
        if (scrollPosition != null && scrollPosition >= 0) {
            listState.scrollToItem(scrollPosition)
        }
    }
    Box(modifier = modifier.fillMaxSize()) {
        if (state.items.isEmpty()) {
            RemotePickerEmptyState(searchMode = state.searchMode)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                itemsIndexed(
                    items = state.items,
                    key = { _, item -> "${item.remote?.name}:${item.path}" },
                ) { index, item ->
                    RemotePickerRow(
                        item = item,
                        state = state,
                        position = index,
                        onEvent = onEvent,
                        thumbnailParamsProvider = thumbnailParamsProvider,
                    )
                }
            }
        }
        FloatingActionButton(
            onClick = { onEvent(RemoteFolderPickerEvent.Confirm) },
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = stringResource(R.string.select),
            )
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
    val selectedColor = colorResource(R.color.selectedItem)
    val background = if (isSelected) Modifier.background(selectedColor) else Modifier
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(background)
                .combinedClickable(
                    onClick = { onEvent(RemoteFolderPickerEvent.ItemClicked(item, position)) },
                    onLongClick = { onEvent(RemoteFolderPickerEvent.ItemLongClicked(item)) },
                ).heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            RemotePickerIcon(
                item = item,
                thumbnailsVisible = state.thumbnailsVisible,
                thumbnailParamsProvider = thumbnailParamsProvider,
            )
        }
        Spacer(Modifier.width(16.dp))
        RemotePickerRowText(
            item = item,
            wrapFileNames = state.wrapFileNames,
            modifier = Modifier.weight(1f),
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
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = if (wrapFileNames) 1 else Int.MAX_VALUE,
            overflow = if (wrapFileNames) TextOverflow.Ellipsis else TextOverflow.Clip,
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
private fun RemotePickerIcon(
    item: FileItem,
    thumbnailsVisible: Boolean,
    thumbnailParamsProvider: () -> Array<String>,
) {
    val context = LocalContext.current
    val sizeLimit =
        remember(context) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            prefs.getLong(
                context.getString(R.string.pref_key_thumbnail_size_limit),
                context.resources.getInteger(R.integer.default_thumbnail_size_limit).toLong(),
            )
        }
    val remote = item.remote
    val isMedia = item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")
    val loadThumbnail =
        thumbnailsVisible &&
            !item.isDir &&
            remote != null &&
            isMedia &&
            item.size <= sizeLimit
    if (loadThumbnail) {
        val signature = "${remote?.name}:${item.path}:${item.modTime}:${item.size}"
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = ctx.getString(R.string.file_icon)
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
            contentDescription = stringResource(R.string.file_icon),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun bindSafThumbnail(
    context: Context,
    imageView: ImageView,
    item: FileItem,
) {
    try {
        val contentUri = SafAccessProvider.getDirectServer(context).getDocumentUri("/" + item.path)
        Glide.with(context).load(contentUri).apply(thumbnailOptions(item)).thumbnail(0.1f).into(imageView)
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
private fun RemotePickerEmptyState(searchMode: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_circle),
                    contentDescription = stringResource(R.string.content_description_circle),
                    tint = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(140.dp),
                )
                Icon(
                    painter =
                        painterResource(
                            if (searchMode) R.drawable.ic_search else R.drawable.ic_folder_open,
                        ),
                    contentDescription =
                        stringResource(
                            if (searchMode) R.string.no_search_results else R.string.empty_folder,
                        ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(80.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(
                    if (searchMode) R.string.no_search_results else R.string.empty_folder,
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}
