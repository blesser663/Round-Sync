@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.Dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.ui.PASSWORD_MAX_LENGTH
import ca.pkay.rcloneexplorer.ui.PASSWORD_MIN_LENGTH
import ca.pkay.rcloneexplorer.ui.PasswordGeneratorUiState
import kotlin.math.roundToInt

@Composable
internal fun PasswordGeneratorDialogContent(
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
        RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
            PasswordOptions(
                state = state,
                onStateChange = onStateChange,
            )
        }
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
        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh),
                contentDescription = stringResource(R.string.password_refresh_content_description),
            )
        }
    }
}

@Composable
private fun PasswordPreview(password: String) {
    RoundSyncSectionCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
    ) {
        SelectionContainer {
            Text(
                text = password,
                modifier = Modifier.fillMaxWidth(),
                style =
                    MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = FontFamily.Monospace,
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
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = lengthLabel,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = length.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = length.toFloat(),
            onValueChange = { newValue ->
                onLengthChange(newValue.roundToInt().coerceIn(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH))
            },
            valueRange = PASSWORD_MIN_LENGTH.toFloat()..PASSWORD_MAX_LENGTH.toFloat(),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = lengthLabel },
        )
    }
}

@Composable
private fun PasswordOptions(
    state: PasswordGeneratorUiState,
    onStateChange: (PasswordGeneratorUiState) -> Unit,
) {
    DialogToggleRow(
        label = stringResource(R.string.password_lower_case_checkbox),
        checked = state.lowerCase,
        onCheckedChange = { onStateChange(state.copy(lowerCase = it)) },
    )
    DialogToggleRow(
        label = stringResource(R.string.password_upper_case_checkbox),
        checked = state.upperCase,
        onCheckedChange = { onStateChange(state.copy(upperCase = it)) },
    )
    DialogToggleRow(
        label = stringResource(R.string.password_numbers_checkbox),
        checked = state.numbers,
        onCheckedChange = { onStateChange(state.copy(numbers = it)) },
    )
    DialogToggleRow(
        label = stringResource(R.string.password_special_chars_checkbox),
        checked = state.specialChars,
        onCheckedChange = { onStateChange(state.copy(specialChars = it)) },
    )
    if (!state.isValid) {
        Text(
            text = stringResource(R.string.nothing_selected),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
