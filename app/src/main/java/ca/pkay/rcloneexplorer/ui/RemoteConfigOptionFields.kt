package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderOptionFieldKind
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigFormState
import ca.pkay.rcloneexplorer.RemoteConfig.SIZE_SUFFIX_OPTIONS
import ca.pkay.rcloneexplorer.RemoteConfig.SizeSuffixParts
import ca.pkay.rcloneexplorer.RemoteConfig.booleanValue
import ca.pkay.rcloneexplorer.RemoteConfig.providerOptionFieldKind
import ca.pkay.rcloneexplorer.RemoteConfig.sizeSuffixParts
import ca.pkay.rcloneexplorer.RemoteConfig.textValue
import ca.pkay.rcloneexplorer.designsystem.RoundSyncTokens
import ca.pkay.rcloneexplorer.rclone.ProviderOption

@Composable
internal fun OptionControl(
    state: RemoteConfigFormState,
    option: ProviderOption,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    val kind = providerOptionFieldKind(option)
    val isError = state.missingRequiredFields.contains(option.name)
    when (kind) {
        ProviderOptionFieldKind.PASSWORD,
        ProviderOptionFieldKind.INTEGER,
        ProviderOptionFieldKind.TEXT,
        -> {
            OptionTextField(
                label = option.name,
                value = state.textValue(option),
                kind = kind,
                isError = isError,
                onValueChange = { value ->
                    onEvent(RemoteConfigFormEvent.FieldValueChanged(option.name, value))
                },
            )
        }

        ProviderOptionFieldKind.DROPDOWN -> {
            LabeledDropdown(
                label = option.name,
                value = state.textValue(option),
                items = option.examples.map { it.Value },
                isError = isError,
                onValueChange = { value ->
                    onEvent(RemoteConfigFormEvent.FieldValueChanged(option.name, value))
                },
            )
        }

        ProviderOptionFieldKind.BOOLEAN -> {
            BooleanOptionRow(
                label = option.name,
                checked = state.booleanValue(option),
                onCheckedChange = { value ->
                    onEvent(RemoteConfigFormEvent.FieldValueChanged(option.name, value.toString()))
                },
            )
        }

        ProviderOptionFieldKind.SIZE_SUFFIX -> {
            SizeSuffixOptionRow(
                parts = state.sizeSuffixParts(option.name),
                isError = isError,
                onNumberChange = { value ->
                    onEvent(RemoteConfigFormEvent.SizeSuffixNumberChanged(option.name, value))
                },
                onSuffixChange = { value ->
                    onEvent(RemoteConfigFormEvent.SizeSuffixSuffixChanged(option.name, value))
                },
            )
        }
    }
}

@Composable
private fun BooleanOptionRow(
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
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SizeSuffixOptionRow(
    parts: SizeSuffixParts,
    isError: Boolean,
    onNumberChange: (String) -> Unit,
    onSuffixChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = parts.number,
            onValueChange = onNumberChange,
            isError = isError,
            label = { Text(stringResource(R.string.dynamic_config_suffixselector_value_hint)) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.weight(1f)) {
            LabeledDropdown(
                label = stringResource(R.string.dynamic_config_suffixselector_suffix_hint),
                value = parts.suffix,
                items = SIZE_SUFFIX_OPTIONS,
                isError = isError,
                onValueChange = onSuffixChange,
            )
        }
    }
}

@Composable
private fun OptionTextField(
    label: String,
    value: String,
    kind: ProviderOptionFieldKind,
    isError: Boolean,
    onValueChange: (String) -> Unit,
) {
    val isPassword = kind == ProviderOptionFieldKind.PASSWORD
    var passwordVisible by remember(label, kind) { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        isError = isError,
        label = { Text(label) },
        singleLine = true,
        visualTransformation =
            if (isPassword && !passwordVisible) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
        keyboardOptions = optionKeyboardOptions(kind),
        trailingIcon =
            if (isPassword) {
                {
                    PasswordVisibilityButton(
                        passwordVisible = passwordVisible,
                        onToggle = { passwordVisible = !passwordVisible },
                    )
                }
            } else {
                null
            },
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun optionKeyboardOptions(kind: ProviderOptionFieldKind): KeyboardOptions =
    when (kind) {
        ProviderOptionFieldKind.INTEGER -> {
            KeyboardOptions(keyboardType = KeyboardType.Number)
        }

        ProviderOptionFieldKind.PASSWORD -> {
            KeyboardOptions(keyboardType = KeyboardType.Password)
        }

        else -> {
            KeyboardOptions.Default
        }
    }

@Composable
private fun PasswordVisibilityButton(
    passwordVisible: Boolean,
    onToggle: () -> Unit,
) {
    IconButton(onClick = onToggle) {
        Icon(
            painter =
                painterResource(
                    if (passwordVisible) {
                        R.drawable.ic_visibility_off_agent2
                    } else {
                        R.drawable.ic_visibility_agent2
                    },
                ),
            contentDescription =
                stringResource(
                    if (passwordVisible) {
                        R.string.agent2_hide_password
                    } else {
                        R.string.agent2_show_password
                    },
                ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabeledDropdown(
    label: String,
    value: String,
    items: List<String>,
    isError: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val expandedLabel = stringResource(R.string.agent3_dropdown_expanded)
    val collapsedLabel = stringResource(R.string.agent3_dropdown_collapsed)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            isError = isError,
            shape = MaterialTheme.shapes.small,
            label = { Text(label) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            modifier =
                Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .semantics {
                        role = Role.DropdownList
                        stateDescription = if (expanded) expandedLabel else collapsedLabel
                    },
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item) },
                    onClick = {
                        onValueChange(item)
                        expanded = false
                    },
                )
            }
        }
    }
}
