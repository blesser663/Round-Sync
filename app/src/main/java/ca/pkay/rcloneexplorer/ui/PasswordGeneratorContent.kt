package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.Dialogs.DialogTitle
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import kotlin.math.roundToInt

@Composable
internal fun PasswordGeneratorContent(
    state: PasswordGeneratorUiState,
    onStateChange: (PasswordGeneratorUiState) -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PasswordGeneratorHeader(onRefresh = onRefresh)
        PasswordPreview(password = state.password)
        PasswordLengthControl(
            length = state.length,
            onLengthChange = { onStateChange(state.copy(length = it)) },
        )
        PasswordOptions(
            state = state,
            onStateChange = onStateChange,
        )
    }
}

@Composable
private fun PasswordGeneratorHeader(onRefresh: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DialogTitle(stringResource(R.string.generate_password_title))
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onRefresh) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = stringResource(R.string.password_refresh_content_description),
            )
        }
    }
}

@Composable
private fun PasswordPreview(password: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, RoundSyncTokens.colors.border),
    ) {
        SelectionContainer {
            Text(
                text = password,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                style =
                    MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    ),
                minLines = 6,
            )
        }
    }
}

@Composable
private fun PasswordLengthControl(
    length: Int,
    onLengthChange: (Int) -> Unit,
) {
    val lengthLabel = stringResource(R.string.password_length_label)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = lengthLabel,
            style = MaterialTheme.typography.titleMedium,
        )
        Slider(
            value = length.toFloat(),
            onValueChange = { newValue ->
                onLengthChange(newValue.roundToInt().coerceIn(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH))
            },
            valueRange = PASSWORD_MIN_LENGTH.toFloat()..PASSWORD_MAX_LENGTH.toFloat(),
            modifier =
                Modifier
                    .weight(1f)
                    .semantics { contentDescription = lengthLabel },
        )
        Text(
            text = length.toString(),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PasswordOptions(
    state: PasswordGeneratorUiState,
    onStateChange: (PasswordGeneratorUiState) -> Unit,
) {
    PasswordOptionRow(
        label = stringResource(R.string.password_lower_case_checkbox),
        checked = state.lowerCase,
        onCheckedChange = { onStateChange(state.copy(lowerCase = it)) },
    )
    PasswordOptionRow(
        label = stringResource(R.string.password_upper_case_checkbox),
        checked = state.upperCase,
        onCheckedChange = { onStateChange(state.copy(upperCase = it)) },
    )
    PasswordOptionRow(
        label = stringResource(R.string.password_numbers_checkbox),
        checked = state.numbers,
        onCheckedChange = { onStateChange(state.copy(numbers = it)) },
    )
    PasswordOptionRow(
        label = stringResource(R.string.password_special_chars_checkbox),
        checked = state.specialChars,
        onCheckedChange = { onStateChange(state.copy(specialChars = it)) },
    )
    if (!state.isValid) {
        Text(
            text = stringResource(R.string.nothing_selected),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PasswordOptionRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
        Text(
            text = label,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
internal fun PasswordGeneratorDisabledButtons(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onDismiss) {
            Text(text = stringResource(R.string.cancel))
        }
        TextButton(
            onClick = {},
            enabled = false,
        ) {
            Text(text = stringResource(R.string.set_password_button))
        }
    }
}
