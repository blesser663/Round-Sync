package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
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
import ca.pkay.rcloneexplorer.rclone.ProviderOption

@Composable
internal fun OptionControl(
    state: RemoteConfigFormState,
    option: ProviderOption,
    onEvent: (RemoteConfigFormEvent) -> Unit,
) {
    val kind = providerOptionFieldKind(option)
    when (kind) {
        ProviderOptionFieldKind.PASSWORD,
        ProviderOptionFieldKind.INTEGER,
        ProviderOptionFieldKind.TEXT,
        -> {
            OptionTextField(
                label = option.name,
                value = state.textValue(option),
                kind = kind,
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
        )
    }
}

@Composable
private fun SizeSuffixOptionRow(
    parts: SizeSuffixParts,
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
            label = { Text(stringResource(R.string.dynamic_config_suffixselector_value_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        LabeledDropdown(
            label = stringResource(R.string.dynamic_config_suffixselector_suffix_hint),
            value = parts.suffix,
            items = SIZE_SUFFIX_OPTIONS,
            onValueChange = onSuffixChange,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OptionTextField(
    label: String,
    value: String,
    kind: ProviderOptionFieldKind,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation =
            if (kind == ProviderOptionFieldKind.PASSWORD) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
        keyboardOptions =
            if (kind == ProviderOptionFieldKind.INTEGER) {
                KeyboardOptions(keyboardType = KeyboardType.Number)
            } else {
                KeyboardOptions.Default
            },
        modifier = Modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabeledDropdown(
    label: String,
    value: String,
    items: List<String>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val expandedLabel = stringResource(R.string.agent3_dropdown_expanded)
    val collapsedLabel = stringResource(R.string.agent3_dropdown_collapsed)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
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
