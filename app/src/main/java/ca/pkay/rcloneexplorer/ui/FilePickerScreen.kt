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
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import java.io.File
import java.util.Locale

@Composable
internal fun FilePickerScreen(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showStorageDialog by rememberSaveable { mutableStateOf(false) }
    var showSortDialog by rememberSaveable { mutableStateOf(false) }
    var showNewFolderDialog by rememberSaveable { mutableStateOf(false) }
    val actionsEnabled = state.actionsEnabled

    LaunchedEffect(actionsEnabled) {
        if (!actionsEnabled) {
            showStorageDialog = false
            showSortDialog = false
            showNewFolderDialog = false
        }
    }

    FilePickerScaffold(
        state = state,
        onEvent = onEvent,
        modifier = modifier,
        onShowStorage = { if (actionsEnabled) showStorageDialog = true },
        onShowSort = { if (actionsEnabled) showSortDialog = true },
        onShowNewFolder = { if (actionsEnabled) showNewFolderDialog = true },
    )

    if (actionsEnabled) {
        FilePickerDialogHost(
            state = state,
            onEvent = onEvent,
            dialogs =
                FilePickerDialogState(
                    showStorage = showStorageDialog,
                    showSort = showSortDialog,
                    showNewFolder = showNewFolderDialog,
                ),
            onDismiss = { kind ->
                when (kind) {
                    FilePickerDialogState.Kind.STORAGE -> showStorageDialog = false
                    FilePickerDialogState.Kind.SORT -> showSortDialog = false
                    FilePickerDialogState.Kind.NEW_FOLDER -> showNewFolderDialog = false
                }
            },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun FilePickerScaffold(
    state: FilePickerState,
    onEvent: (FilePickerEvent) -> Unit,
    modifier: Modifier,
    onShowStorage: () -> Unit,
    onShowSort: () -> Unit,
    onShowNewFolder: () -> Unit,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            FilePickerTopBar(
                state = state,
                onEvent = onEvent,
                onShowStorage = onShowStorage,
                onShowSort = onShowSort,
                onShowNewFolder = onShowNewFolder,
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
                if (state.actionsEnabled) {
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
                    if (state.showNewFolderAction) {
                        PickerTopBarAction(
                            iconRes = R.drawable.ic_create_new_folder,
                            labelRes = R.string.new_folder,
                            onClick = onShowNewFolder,
                        )
                    }
                    if (state.showSelectAllAction) {
                        PickerTopBarAction(
                            iconRes = R.drawable.ic_select_all,
                            labelRes = R.string.select_all,
                            onClick = { onEvent(FilePickerEvent.ToggleSelectAll) },
                        )
                    }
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
                        contentDescription = null,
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
    val currentLocationLabel = stringResource(R.string.agent1_breadcrumb_current_location)
    val interactionModifier =
        if (isCurrent) {
            Modifier.semantics(mergeDescendants = true) {
                selected = true
                stateDescription = currentLocationLabel
            }
        } else {
            Modifier.clickable(onClick = onClick, role = Role.Button)
        }
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(interactionModifier)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRoot) {
            Icon(
                painter = painterResource(R.drawable.twotone_home_24),
                contentDescription = null,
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
        when {
            state.isLoading -> {
                FilePickerLoadingState()
            }

            state.listingError != null || state.error != null -> {
                FilePickerErrorState(
                    isStorageUnavailable = state.listingError != null,
                    onRetry = { onEvent(FilePickerEvent.Retry) },
                )
            }

            state.isEmpty -> {
                FilePickerEmptyState()
            }

            else -> {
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
}

@Composable
private fun FilePickerLoadingState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.loading),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FilePickerErrorState(
    isStorageUnavailable: Boolean,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(80.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text =
                    stringResource(
                        if (isStorageUnavailable) {
                            R.string.local_storage_unavailable
                        } else {
                            R.string.error_getting_dir_content
                        },
                    ),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry) {
                Text(text = stringResource(R.string.retry_failed_sync))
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
    val rowAlpha = if (isUnavailableDestination(entry, state)) 0.5f else 1f
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .alpha(rowAlpha)
                .then(filePickerRowModifier(entry, state, selected, onEvent))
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
            FilePickerSelectionCheckbox(entry = entry, selected = selected, onEvent = onEvent)
        }
    }
}

private fun isUnavailableDestination(
    entry: FilePickerEntry,
    state: FilePickerState,
): Boolean = state.destinationPickerType && !entry.isDir

@OptIn(ExperimentalFoundationApi::class)
private fun filePickerRowModifier(
    entry: FilePickerEntry,
    state: FilePickerState,
    selected: Boolean,
    onEvent: (FilePickerEvent) -> Unit,
): Modifier =
    when {
        isUnavailableDestination(entry, state) -> {
            Modifier.semantics(mergeDescendants = true) { disabled() }
        }

        state.destinationPickerType -> {
            Modifier.clickable(
                onClick = { onEvent(FilePickerEvent.EntryClicked(entry)) },
                role = Role.Button,
            )
        }

        entry.isDir -> {
            Modifier
                .combinedClickable(
                    onClick = { onEvent(FilePickerEvent.EntryClicked(entry)) },
                    onLongClick = { onEvent(FilePickerEvent.EntryLongClicked(entry)) },
                    role = Role.Button,
                ).semantics { this.selected = selected }
        }

        else -> {
            Modifier
                .combinedClickable(
                    onClick = { onEvent(FilePickerEvent.ToggleSelection(entry.path)) },
                    onLongClick = { onEvent(FilePickerEvent.EntryLongClicked(entry)) },
                    role = Role.Checkbox,
                ).semantics {
                    toggleableState = ToggleableState(selected)
                }
        }
    }

@Composable
private fun FilePickerSelectionCheckbox(
    entry: FilePickerEntry,
    selected: Boolean,
    onEvent: (FilePickerEvent) -> Unit,
) {
    if (entry.isDir) {
        val selectEntryLabel = stringResource(R.string.agent1_file_picker_select_item, entry.name)
        Box(
            modifier =
                Modifier
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                        onValueChange = { onEvent(FilePickerEvent.ToggleSelection(entry.path)) },
                    ).semantics { contentDescription = selectEntryLabel },
        ) {
            Checkbox(checked = selected, onCheckedChange = null)
        }
    } else {
        Checkbox(checked = selected, onCheckedChange = null)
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
                    contentDescription = null
                }
            },
            update = { imageView ->
                val options = RequestOptions().centerCrop().placeholder(R.drawable.ic_file)
                Glide
                    .with(imageView)
                    .load(File(entry.path))
                    .apply(options)
                    .into(imageView)
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Icon(
            painter =
                painterResource(
                    if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                ),
            contentDescription = null,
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
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(140.dp),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_folder_open),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(80.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.empty_folder),
                modifier = Modifier.semantics { heading() },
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
