package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderOptionFieldKind
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigFormState
import ca.pkay.rcloneexplorer.RemoteConfig.SIZE_SUFFIX_OPTIONS
import ca.pkay.rcloneexplorer.RemoteConfig.booleanValue
import ca.pkay.rcloneexplorer.RemoteConfig.isRemoteNameFieldVisible
import ca.pkay.rcloneexplorer.RemoteConfig.providerOptionFieldKind
import ca.pkay.rcloneexplorer.RemoteConfig.sizeSuffixParts
import ca.pkay.rcloneexplorer.RemoteConfig.textValue
import ca.pkay.rcloneexplorer.RemoteConfig.visibleProviderOptions
import ca.pkay.rcloneexplorer.rclone.ProviderOption

@Composable
internal fun DynamicRemoteConfigScreen(
    state: RemoteConfigFormState,
    onRemoteNameChange: (String) -> Unit,
    onFieldValueChange: (String, String) -> Unit,
    onSizeSuffixNumberChange: (String, String) -> Unit,
    onSizeSuffixSuffixChange: (String, String) -> Unit,
    onNext: () -> Unit,
    onCancelAuth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (state.authInProgress) {
            OAuthProgress(onCancelAuth = onCancelAuth)
        } else {
            RemoteConfigForm(
                state = state,
                onRemoteNameChange = onRemoteNameChange,
                onFieldValueChange = onFieldValueChange,
                onSizeSuffixNumberChange = onSizeSuffixNumberChange,
                onSizeSuffixSuffixChange = onSizeSuffixSuffixChange,
                onNext = onNext,
            )
        }
    }
}

@Composable
private fun OAuthProgress(onCancelAuth: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.waiting_for_code),
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(onClick = onCancelAuth) {
                Text(text = stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
private fun RemoteConfigForm(
    state: RemoteConfigFormState,
    onRemoteNameChange: (String) -> Unit,
    onFieldValueChange: (String, String) -> Unit,
    onSizeSuffixNumberChange: (String, String) -> Unit,
    onSizeSuffixSuffixChange: (String, String) -> Unit,
    onNext: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        val titleLabel = stringResource(R.string.remote_properties_remote_name)
        val options = visibleProviderOptions(state.options, state.query, state.showAdvanced)
        val titleVisible = isRemoteNameFieldVisible(state.query, titleLabel)
        if (options.isEmpty() && !titleVisible) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.dynamic_config_no_matching_options),
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (titleVisible) {
                    item(key = "remote_name") {
                        RemoteNameCard(
                            remoteName = state.remoteName,
                            nameLocked = state.nameLocked,
                            titleLabel = titleLabel,
                            onRemoteNameChange = onRemoteNameChange,
                        )
                    }
                }
                items(options, key = { "option_${it.name}" }) { option ->
                    OptionCard(
                        state = state,
                        option = option,
                        onFieldValueChange = onFieldValueChange,
                        onSizeSuffixNumberChange = onSizeSuffixNumberChange,
                        onSizeSuffixSuffixChange = onSizeSuffixSuffixChange,
                    )
                }
            }
        }
        FloatingActionButton(
            onClick = onNext,
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(32.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_twotone_save_24),
                contentDescription =
                    stringResource(
                        if (state.useOauth) {
                            R.string.next
                        } else {
                            R.string.save
                        },
                    ),
            )
        }
    }
}

@Composable
private fun RemoteNameCard(
    remoteName: String,
    nameLocked: Boolean,
    titleLabel: String,
    onRemoteNameChange: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = titleLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            OutlinedTextField(
                value = remoteName,
                onValueChange = onRemoteNameChange,
                enabled = !nameLocked,
                label = { Text(stringResource(R.string.remote_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OptionCard(
    state: RemoteConfigFormState,
    option: ProviderOption,
    onFieldValueChange: (String, String) -> Unit,
    onSizeSuffixNumberChange: (String, String) -> Unit,
    onSizeSuffixSuffixChange: (String, String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = option.getNameCapitalized(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (option.help.isNotBlank()) {
                Text(
                    text = option.help,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            OptionControl(
                state = state,
                option = option,
                onFieldValueChange = onFieldValueChange,
                onSizeSuffixNumberChange = onSizeSuffixNumberChange,
                onSizeSuffixSuffixChange = onSizeSuffixSuffixChange,
            )
        }
    }
}

@Composable
private fun OptionControl(
    state: RemoteConfigFormState,
    option: ProviderOption,
    onFieldValueChange: (String, String) -> Unit,
    onSizeSuffixNumberChange: (String, String) -> Unit,
    onSizeSuffixSuffixChange: (String, String) -> Unit,
) {
    when (providerOptionFieldKind(option)) {
        ProviderOptionFieldKind.PASSWORD,
        ProviderOptionFieldKind.INTEGER,
        ProviderOptionFieldKind.TEXT -> {
            OptionTextField(
                label = option.name,
                value = state.textValue(option),
                kind = providerOptionFieldKind(option),
                onValueChange = { value -> onFieldValueChange(option.name, value) },
            )
        }

        ProviderOptionFieldKind.DROPDOWN -> {
            LabeledDropdown(
                label = option.name,
                value = state.textValue(option),
                items = option.examples.map { it.Value },
                onValueChange = { value -> onFieldValueChange(option.name, value) },
            )
        }

        ProviderOptionFieldKind.BOOLEAN -> {
            val checked = state.booleanValue(option)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = checked,
                            role = Role.Checkbox,
                            onValueChange = { value -> onFieldValueChange(option.name, value.toString()) },
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null,
                )
                Text(
                    text = option.name,
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        ProviderOptionFieldKind.SIZE_SUFFIX -> {
            val parts = state.sizeSuffixParts(option.name)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = parts.number,
                    onValueChange = { value -> onSizeSuffixNumberChange(option.name, value) },
                    label = { Text(stringResource(R.string.dynamic_config_suffixselector_value_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                LabeledDropdown(
                    label = stringResource(R.string.dynamic_config_suffixselector_suffix_hint),
                    value = parts.suffix,
                    items = SIZE_SUFFIX_OPTIONS,
                    onValueChange = { value -> onSizeSuffixSuffixChange(option.name, value) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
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
                    .fillMaxWidth(),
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
