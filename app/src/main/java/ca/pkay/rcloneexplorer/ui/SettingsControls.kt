package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSectionCard
import ca.pkay.rcloneexplorer.designsystem.RoundSyncSpacing

private val SETTINGS_MIN_TOUCH_HEIGHT = 48.dp
private const val DISABLED_CONTENT_ALPHA = 0.38f

internal val FormContentMaxWidth = 720.dp
internal val ListContentMaxWidth = 840.dp

@Composable
internal fun SettingsPage(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = FormContentMaxWidth)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(RoundSyncSpacing.Medium),
                verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Medium),
                content = content,
            )
        }
    }
}

@Composable
internal fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.Small),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier =
                Modifier
                    .padding(start = 4.dp)
                    .semantics { heading() },
        )
        RoundSyncSectionCard(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    summary: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = SETTINGS_MIN_TOUCH_HEIGHT)
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ).padding(vertical = RoundSyncSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!summary.isNullOrEmpty()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(RoundSyncSpacing.Medium))
        Switch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

@Composable
internal fun SettingsActionRow(
    title: String,
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val titleColor =
        if (enabled) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA)
        }
    val summaryColor =
        if (enabled) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DISABLED_CONTENT_ALPHA)
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = SETTINGS_MIN_TOUCH_HEIGHT)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { if (!enabled) disabled() }
                .padding(vertical = RoundSyncSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, color = titleColor)
        if (!summary.isNullOrEmpty()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = summaryColor,
            )
        }
    }
}

@Composable
internal fun SettingsButtonRow(
    title: String,
    summary: String?,
    buttonText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = SETTINGS_MIN_TOUCH_HEIGHT)
                .padding(vertical = RoundSyncSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!summary.isNullOrEmpty()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(RoundSyncSpacing.Small))
        Button(onClick = onClick) {
            Text(buttonText)
        }
    }
}

@Suppress("LongParameterList")
@Composable
internal fun SettingsDropdownRow(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedText = options.getOrNull(selectedIndex) ?: options.firstOrNull().orEmpty()
    LaunchedEffect(enabled) {
        if (!enabled) {
            expanded = false
        }
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = RoundSyncSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(RoundSyncSpacing.ExtraSmall),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = labelColor(enabled),
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            SettingsDropdownButton(
                selectedText = selectedText,
                enabled = enabled,
                expanded = expanded,
                onClick = { if (enabled) expanded = true },
            )
            DropdownMenu(
                expanded = expanded && enabled,
                onDismissRequest = { expanded = false },
            ) {
                options.forEachIndexed { index, option ->
                    SettingsDropdownMenuItem(
                        option = option,
                        isSelected = index == selectedIndex,
                        onClick = {
                            expanded = false
                            if (enabled) {
                                onSelect(index)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsDropdownButton(
    selectedText: String,
    enabled: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val expandedDescription = stringResource(R.string.agent3_dropdown_expanded)
    val collapsedDescription = stringResource(R.string.agent3_dropdown_collapsed)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = SETTINGS_MIN_TOUCH_HEIGHT)
                .semantics {
                    role = Role.DropdownList
                    stateDescription =
                        if (expanded) expandedDescription else collapsedDescription
                },
    ) {
        Text(text = selectedText, modifier = Modifier.weight(1f))
        Text(
            text = "▾",
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun SettingsDropdownMenuItem(
    option: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(option) },
        onClick = onClick,
        modifier = Modifier.semantics { selected = isSelected },
    )
}

@Composable
private fun labelColor(enabled: Boolean): Color =
    if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA)
    }

@Composable
internal fun SettingsOutlinedTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    options: SettingsTextFieldOptions = SettingsTextFieldOptions(),
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        enabled = options.enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = options.keyboardType),
        visualTransformation =
            if (options.password) {
                PasswordVisualTransformation()
            } else {
                androidx.compose.ui.text.input.VisualTransformation.None
            },
        trailingIcon =
            if (!options.password && options.enabled && value.isNotEmpty()) {
                {
                    ClearTextFieldButton(onClear = { onValueChange("") })
                }
            } else {
                null
            },
        modifier = modifier.fillMaxWidth().padding(vertical = RoundSyncSpacing.ExtraSmall),
    )
}
