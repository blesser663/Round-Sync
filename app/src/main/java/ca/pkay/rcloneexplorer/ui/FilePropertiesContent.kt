package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Dialogs.DialogButtons
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens

@Composable
internal fun FilePropertiesContent(
    state: FilePropertiesUiState,
    onHashClick: (HashKind) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PropertySection(label = stringResource(R.string.filename)) {
            SelectableValue(state.item.name)
        }
        if (state.showModifiedTime) {
            PropertySection(label = stringResource(R.string.modified_time)) {
                SelectableValue(state.item.formattedModTime)
            }
        }
        if (state.showSize) {
            PropertySection(label = stringResource(R.string.size)) {
                SelectableValue(state.item.humanReadableSize)
            }
        }
        if (state.showHashes) {
            HorizontalDivider(color = RoundSyncTokens.colors.border)
            HashSection(
                label = stringResource(R.string.md5),
                labelColor = MaterialTheme.colorScheme.primary,
                value = state.md5Text ?: stringResource(R.string.tap_to_calculate),
                selectable = state.md5Selectable,
                onClick = { onHashClick(HashKind.MD5) },
            )
            HashSection(
                label = stringResource(R.string.sha1),
                labelColor = MaterialTheme.colorScheme.secondary,
                value = state.sha1Text ?: stringResource(R.string.tap_to_calculate),
                selectable = state.sha1Selectable,
                onClick = { onHashClick(HashKind.SHA1) },
            )
        }
        DialogButtons(
            negativeText = null,
            positiveText = stringResource(R.string.ok),
            onNegative = {},
            onPositive = onDismiss,
        )
    }
}

@Composable
private fun PropertySection(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        content()
    }
}

@Composable
private fun SelectableValue(text: String) {
    SelectionContainer {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun HashSection(
    label: String,
    labelColor: Color,
    value: String,
    selectable: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = labelColor,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        if (selectable) {
            SelectableValue(value)
        } else {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
