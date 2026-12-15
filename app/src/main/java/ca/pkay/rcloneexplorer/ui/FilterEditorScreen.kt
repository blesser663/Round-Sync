package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.FilterViewModel
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing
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
            RoundSyncTopAppBar(
                title = stringResource(R.string.title_activity_filter),
                onBack = onBack,
            )
        },
        floatingActionButton = {
            SaveFilterButton(enabled = canSave, onSave = callbacks.onSave)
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
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(RoundSyncSpacing.Medium),
            )
        }
    }
}

@Composable
private fun SaveFilterButton(
    enabled: Boolean,
    onSave: () -> Unit,
) {
    FloatingActionButton(
        onClick = { if (enabled) onSave() },
        modifier = Modifier.semantics { if (!enabled) disabled() },
        containerColor =
            if (enabled) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        contentColor =
            if (enabled) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_twotone_save_24),
            contentDescription = stringResource(R.string.save),
        )
    }
}

@Composable
private fun FilterLoading(modifier: Modifier = Modifier) {
    Column(
        modifier =
            modifier
                .fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun FilterEditorContent(
    state: FilterViewModel.UiState,
    callbacks: FilterEditorCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
    ) {
        RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.filter_edit_label_name),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(RoundSyncSpacing.Small))
            OutlinedTextField(
                value = state.title,
                onValueChange = callbacks.onTitleChange,
                label = { Text(stringResource(R.string.filter_edit_hint_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.filter_edit_label_filters),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(RoundSyncSpacing.Small))
            state.entries.forEachIndexed { index, entry ->
                FilterEntryRow(
                    entry = entry,
                    onChanged = { filterType, filter ->
                        callbacks.onEntryChanged(index, filterType, filter)
                    },
                    onRemove = { callbacks.onRemoveEntry(index) },
                )
            }
            Button(onClick = callbacks.onAddEntry) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = null,
                )
                Spacer(Modifier.padding(horizontal = RoundSyncSpacing.ExtraSmall))
                Text(stringResource(R.string.filter_edit_add_filter_button))
            }
        }
        Spacer(Modifier.height(72.dp))
    }
}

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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = entry.filterType == FilterEntry.FILTER_INCLUDE,
                onClick = { onChanged(FilterEntry.FILTER_INCLUDE, entry.filter) },
                label = { Text(stringResource(R.string.filter_entry_filtertype_include)) },
            )
            Spacer(Modifier.padding(horizontal = RoundSyncSpacing.ExtraSmall))
            FilterChip(
                selected = entry.filterType == FilterEntry.FILTER_EXCLUDE,
                onClick = { onChanged(FilterEntry.FILTER_EXCLUDE, entry.filter) },
                label = { Text(stringResource(R.string.filter_entry_filtertype_exclude)) },
            )
            Spacer(Modifier.weight(1f))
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
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
