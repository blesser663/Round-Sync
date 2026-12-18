package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.TaskEditorViewModel
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

@Composable
internal fun FilterSelector(
    state: TaskEditorViewModel.UiState,
    callbacks: TaskEditorCallbacks,
) {
    if (state.filters.isEmpty()) {
        RoundSyncButton(
            text = stringResource(R.string.add_filter),
            onClick = callbacks.onCreateFilter,
            style = RoundSyncButtonStyle.Tonal,
            iconRes = R.drawable.ic_add,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoundSyncSpacing.CardHorizontal,
                        vertical = RoundSyncSpacing.Small,
                    ),
        )
        return
    }
    val noFilter = stringResource(R.string.task_edit_filter_nofilter)
    val options = listOf(noFilter) + state.filters.map { it.title }
    val selectedIndex = state.filters.indexOfFirst { it.id == state.filterId } + 1
    val selectedFilter = state.filters.firstOrNull { it.id == state.filterId }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoundSyncSpacing.CardHorizontal,
                    vertical = RoundSyncSpacing.Small,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterDropdown(
            options = options,
            selectedIndex = selectedIndex,
            noFilter = noFilter,
            modifier = Modifier.weight(1f),
        ) { index ->
            val filterId =
                if (index == 0) {
                    null
                } else {
                    state.filters.getOrNull(index - 1)?.id
                }
            callbacks.onFilterSelected(filterId)
        }
        FilterOptionsMenu(selectedFilter = selectedFilter, callbacks = callbacks)
    }
}

@Composable
private fun FilterDropdown(
    options: List<String>,
    selectedIndex: Int,
    noFilter: String,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val expandedLabel = stringResource(R.string.agent3_dropdown_expanded)
    val collapsedLabel = stringResource(R.string.agent3_dropdown_collapsed)
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            shape = MaterialTheme.shapes.small,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        role = Role.DropdownList
                        stateDescription = if (expanded) expandedLabel else collapsedLabel
                    },
            contentPadding =
                PaddingValues(
                    horizontal = 14.dp,
                    vertical = 8.dp,
                ),
        ) {
            Text(
                text = options.getOrElse(selectedIndex) { noFilter },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(RoundSyncSpacing.Small))
            Icon(
                painter = painterResource(R.drawable.ic_arrow_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier =
                    Modifier
                        .size(18.dp)
                        .rotate(if (expanded) -90f else 90f),
            )
        }
        FilterDropdownMenu(
            expanded = expanded,
            options = options,
            selectedIndex = selectedIndex,
            onDismiss = { expanded = false },
            onSelect = { index ->
                expanded = false
                onSelect(index)
            },
        )
    }
}

@Composable
private fun FilterDropdownMenu(
    expanded: Boolean,
    options: List<String>,
    selectedIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        options.forEachIndexed { index, title ->
            DropdownMenuItem(
                text = { Text(title) },
                modifier = Modifier.semantics { this.selected = (index == selectedIndex) },
                onClick = { onSelect(index) },
            )
        }
    }
}

@Composable
private fun FilterOptionsMenu(
    selectedFilter: Filter?,
    callbacks: TaskEditorCallbacks,
) {
    var expanded by remember { mutableStateOf(false) }
    var filterPendingDelete by remember { mutableStateOf<Filter?>(null) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.task_edit_filter_options_button),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            if (selectedFilter != null) {
                FilterEditDeleteItems(
                    selectedFilter = selectedFilter,
                    callbacks = callbacks,
                    onDeleteRequest = { filterPendingDelete = selectedFilter },
                    onDismiss = { expanded = false },
                )
            }
            FilterMenuItem(
                labelRes = R.string.add_filter,
                iconRes = R.drawable.ic_add,
                onClick = callbacks.onCreateFilter,
                onDismiss = { expanded = false },
            )
        }
    }
    filterPendingDelete?.let { pending ->
        DeleteFilterConfirmationDialog(
            filter = pending,
            onDelete = { callbacks.onDeleteFilter(pending) },
            onDismiss = { filterPendingDelete = null },
        )
    }
}

@Composable
private fun DeleteFilterConfirmationDialog(
    filter: Filter,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.agent3_task_edit_filter_delete_title)) },
        text = {
            Text(
                stringResource(
                    R.string.agent3_task_edit_filter_delete_message,
                    filter.title,
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onDelete()
                },
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun FilterEditDeleteItems(
    selectedFilter: Filter,
    callbacks: TaskEditorCallbacks,
    onDeleteRequest: () -> Unit,
    onDismiss: () -> Unit,
) {
    FilterMenuItem(
        labelRes = R.string.edit,
        iconRes = R.drawable.ic_edit_black,
        onClick = { callbacks.onEditFilter(selectedFilter) },
        onDismiss = onDismiss,
    )
    FilterMenuItem(
        labelRes = R.string.delete,
        iconRes = R.drawable.ic_delete_black,
        onClick = onDeleteRequest,
        onDismiss = onDismiss,
    )
}

@Composable
private fun FilterMenuItem(
    labelRes: Int,
    iconRes: Int,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        leadingIcon = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
            )
        },
        onClick = {
            onDismiss()
            onClick()
        },
    )
}
