package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.FilterViewModel
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButton
import ca.pkay.rcloneexplorer.designsystem.RoundSyncButtonStyle
import ca.pkay.rcloneexplorer.designsystem.RoundSyncLoadingState
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTopAppBar

@Composable
internal fun FilterEditorScreen(
    state: FilterViewModel.UiState,
    callbacks: FilterEditorCallbacks,
    onBack: () -> Unit,
) {
    val canSave = !state.loading && !state.saving
    Scaffold(
        topBar = {
            Column {
                RoundSyncTopAppBar(
                    title = stringResource(R.string.title_activity_filter),
                    onBack = onBack,
                )
                if (state.saving) {
                    val savingLabel = stringResource(R.string.filter_saving)
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = savingLabel },
                    )
                }
            }
        },
        floatingActionButton = {
            SaveFilterButton(
                enabled = canSave,
                onSave = callbacks.onSave,
                modifier = Modifier.imePadding(),
            )
        },
    ) { padding ->
        if (state.loading) {
            FilterLoading(modifier = Modifier.padding(padding))
        } else {
            FilterEditorContent(
                state = state,
                callbacks = callbacks,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
            )
        }
    }
}

@Composable
private fun SaveFilterButton(
    enabled: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SaveActionFab(
        enabled = enabled,
        onClick = onSave,
        contentDescription = stringResource(R.string.save),
        modifier = modifier,
    )
}

@Composable
private fun FilterLoading(modifier: Modifier = Modifier) {
    RoundSyncLoadingState(
        label = stringResource(R.string.filter_loading),
        modifier = modifier,
    )
}

@Composable
private fun FilterEditorContent(
    state: FilterViewModel.UiState,
    callbacks: FilterEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = FormContentMaxWidth)
                    .fillMaxSize()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = RoundSyncSpacing.PageHorizontal,
                        vertical = RoundSyncSpacing.PageVertical,
                    ),
            verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
        ) {
            RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.filter_edit_label_name),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(RoundSyncSpacing.Small))
                OutlinedTextField(
                    value = state.title,
                    onValueChange = callbacks.onTitleChange,
                    label = { Text(stringResource(R.string.filter_edit_hint_title)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FilterRulesCard(entries = state.entries, callbacks = callbacks)
            Spacer(Modifier.height(72.dp))
        }
    }
}

@Composable
private fun FilterRulesCard(
    entries: List<FilterEntry>,
    callbacks: FilterEditorCallbacks,
) {
    RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.filter_edit_label_filters),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(RoundSyncSpacing.Small))
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.filter_empty_entries),
                modifier = Modifier.padding(bottom = RoundSyncSpacing.Small),
                style = MaterialTheme.typography.bodyMedium,
                color = RoundSyncTokens.colors.secondaryText,
            )
        }
        entries.forEachIndexed { index, entry ->
            FilterEntryRow(
                entry = entry,
                onChanged = { filterType, filter ->
                    callbacks.onEntryChanged(index, filterType, filter)
                },
                onRemove = { callbacks.onRemoveEntry(index) },
            )
        }
        RoundSyncButton(
            text = stringResource(R.string.filter_edit_add_filter_button),
            onClick = callbacks.onAddEntry,
            style = RoundSyncButtonStyle.Tonal,
            iconRes = R.drawable.ic_add,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterEntryRow(
    entry: FilterEntry,
    onChanged: (filterType: Int, filter: String) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = RoundSyncSpacing.ExtraSmall),
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraSmall),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraSmall),
            ) {
                FilterChip(
                    selected = entry.filterType == FilterEntry.FILTER_INCLUDE,
                    onClick = { onChanged(FilterEntry.FILTER_INCLUDE, entry.filter) },
                    label = { Text(stringResource(R.string.filter_entry_filtertype_include)) },
                )
                FilterChip(
                    selected = entry.filterType == FilterEntry.FILTER_EXCLUDE,
                    onClick = { onChanged(FilterEntry.FILTER_EXCLUDE, entry.filter) },
                    label = { Text(stringResource(R.string.filter_entry_filtertype_exclude)) },
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(R.string.delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        OutlinedTextField(
            value = entry.filter,
            onValueChange = { onChanged(entry.filterType, it) },
            label = { Text(stringResource(R.string.filter_entry_filter_text)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
