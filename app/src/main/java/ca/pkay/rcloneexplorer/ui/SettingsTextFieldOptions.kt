package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.text.input.KeyboardType

internal data class SettingsTextFieldOptions(
    val enabled: Boolean = true,
    val keyboardType: KeyboardType = KeyboardType.Text,
    val password: Boolean = false,
)
