@file:Suppress("TooManyFunctions")

package ca.pkay.rcloneexplorer.ui

import android.text.format.DateUtils
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerEntry
import ca.pkay.rcloneexplorer.feature.explorer.FilePickerState
import ca.pkay.rcloneexplorer.feature.explorer.SortField
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import java.io.File
import java.util.Locale

internal sealed interface FilePickerEvent {
    data object Back : FilePickerEvent

    data object Confirm : FilePickerEvent

    data object ToggleSelectAll : FilePickerEvent

    data class EntryClicked(val entry: FilePickerEntry) : FilePickerEvent

    data class EntryLongClicked(val entry: FilePickerEntry) : FilePickerEvent

    data class ToggleSelection(val path: String) : FilePickerEvent

    data class NavigateTo(val path: String) : FilePickerEvent

    data class SortSelected(
        val field: SortField,
        val ascending: Boolean,
    ) : FilePickerEvent

    data class CreateFolder(val name: String) : FilePickerEvent

    data class SwitchStorage(val path: String) : FilePickerEvent
}

@Composable
internal fun FilePickerScreen(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showStorageDialog by rememberSaveable { mutableStateOf(false) }
    var showSortDialog by rememberSaveable { mutableStateOf(false) }
    var showNewFolderDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            FilePickerTopBar(
                state = state,
                onEvent = onEvent,
                onShowStorage = { showStorageDialog = true },
                onShowSort = { showSortDialog = true },
                onShowNewFolder = { showNewFolderDialog = true },
            )
        },
        floatingActionButton = {
            if (state.showConfirmFab) {
                FloatingActionButton(onClick = { onEvent(FilePickerEvent.Confirm) }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = stringResource(R.string.select),
                    )
                }
            }
        },
    ) { padding ->
        FilePickerContent(
            state = state,
            onEvent = onEvent,
            modifier = Modifier.padding(padding),
        )
    }

    FilePickerDialogHost(
        state = state,
        onEvent = onEvent,
        showStorageDialog = showStorageDialog,
        showSortDialog = showSortDialog,
        showNewFolderDialog = showNewFolderDialog,
        onDismissStorage = { showStorageDialog = false },
        onDismissSort = { showSortDialog = false },
        onDismissNewFolder = { showNewFolderDialog = false },
    )
}

@Composable
private fun FilePickerTopBar(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    onShowStorage: () -> Unit,
    onShowSort: () -> Unit,
    onShowNewFolder: () -> Unit,
) {
    val title =
        if (state.isAtRoot) {
            stringResource(R.string.file_picker_root_title)
        } else {
            state.currentDirectoryName
        }
    Column {
        RoundSyncTopAppBar(
            title = title,
            onBack = { onEvent(FilePickerEvent.Back) },
            actions = {
                PickerTopBarAction(
                    iconRes = R.drawable.ic_sd_storage,
                    labelRes = R.string.menu_select_storage,
                    onClick = onShowStorage,
                )
                PickerTopBarAction(
                    iconRes = R.drawable.ic_sort,
                    labelRes = R.string.sort,
                    onClick = onShowSort,
                )
                if (!state.destinationPickerType) {
                    PickerTopBarAction(
                        iconRes = R.drawable.ic_create_new_folder,
                        labelRes = R.string.new_folder,
                        onClick = onShowNewFolder,
                    )
                    PickerTopBarAction(
                        iconRes = R.drawable.ic_select_all,
                        labelRes = R.string.select_all,
                        onClick = { onEvent(FilePickerEvent.ToggleSelectAll) },
                    )
                }
            },
        )
        FilePickerBreadcrumbs(state = state, onEvent = onEvent)
    }
}

@Composable
private fun PickerTopBarAction(
    iconRes: Int,
    labelRes: Int,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(labelRes),
        )
    }
}

@Composable
private fun FilePickerBreadcrumbs(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.breadcrumbs.forEachIndexed { index, crumb ->
                if (index > 0) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_right),
                        contentDescription = stringResource(R.string.breadcrumb_next_description),
                        modifier = Modifier.size(20.dp),
                    )
                }
                BreadcrumbItem(
                    title = crumb.title,
                    isRoot = crumb.isRoot,
                    isCurrent = crumb.path == state.currentPath,
                    onClick = { onEvent(FilePickerEvent.NavigateTo(crumb.path)) },
                )
            }
        }
    }
}

@Composable
private fun BreadcrumbItem(
    title: String,
    isRoot: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val color =
        if (isCurrent) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRoot) {
            Icon(
                painter = painterResource(R.drawable.twotone_home_24),
                contentDescription = stringResource(R.string.breadcrumb_home_description),
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = title,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilePickerContent(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        if (state.isEmpty) {
            FilePickerEmptyState()
        } else {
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
            LazyColumn(
                modifier = listModifier,
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(items = state.entries, key = { it.path }) { entry ->
                    FilePickerRow(entry = entry, state = state, onEvent = onEvent)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilePickerRow(
    entry: FilePickerEntry,
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
) {
    val selected = state.selectedPaths.contains(entry.path)
    val rowAlpha = if (state.destinationPickerType && !entry.isDir) 0.5f else 1f
    val rowModifier =
        if (state.destinationPickerType && !entry.isDir) {
            Modifier
        } else {
            Modifier.combinedClickable(
                onClick = {
                    if (entry.isDir) {
                        onEvent(FilePickerEvent.EntryClicked(entry))
                    } else {
                        onEvent(FilePickerEvent.ToggleSelection(entry.path))
                    }
                },
                onLongClick =
                    if (state.destinationPickerType) {
                        null
                    } else {
                        { onEvent(FilePickerEvent.EntryLongClicked(entry)) }
                    },
            )
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .alpha(rowAlpha)
                .then(rowModifier)
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            FilePickerIcon(entry = entry)
        }
        Spacer(Modifier.width(16.dp))
        FilePickerRowText(entry = entry, modifier = Modifier.weight(1f))
        if (!state.destinationPickerType) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onEvent(FilePickerEvent.ToggleSelection(entry.path)) },
            )
        }
    }
}

@Composable
private fun FilePickerRowText(
    entry: FilePickerEntry,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = relativeTime(entry.modTime),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!entry.isDir) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.interpunct),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatFilePickerSize(entry.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FilePickerIcon(entry: FilePickerEntry) {
    val mimeType =
        remember(entry.path) {
            FileItem.getMimeType("application/octet-stream", entry.path)
        }
    val isMedia =
        !entry.isDir &&
            mimeType != null &&
            (mimeType.startsWith("image") || mimeType.startsWith("video"))
    if (isMedia) {
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = ctx.getString(R.string.file_icon)
                }
            },
            update = { imageView ->
                val options = RequestOptions().centerCrop().placeholder(R.drawable.ic_file)
                Glide.with(imageView).load(File(entry.path)).apply(options).into(imageView)
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Icon(
            painter =
                painterResource(
                    if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                ),
            contentDescription = stringResource(R.string.file_icon),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FilePickerEmptyState() {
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
                    painter = painterResource(R.drawable.ic_folder_open),
                    contentDescription = stringResource(R.string.empty_folder),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(80.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.empty_folder),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun relativeTime(modTime: Long): String =
    DateUtils
        .getRelativeTimeSpanString(modTime, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        .toString()

internal fun formatFilePickerSize(size: Long): String {
    val unit = 1000
    if (size < unit) return "$size B"
    val exp = (Math.log(size.toDouble()) / Math.log(unit.toDouble())).toInt()
    val prefix = "kMGTPE"[exp - 1]
    return String.format(
        Locale.US,
        "%.1f %sB",
        size / Math.pow(unit.toDouble(), exp.toDouble()),
        prefix,
    )
}
