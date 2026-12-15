package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.PASSWORD_MAX_LENGTH
import ca.pkay.rcloneexplorer.ui.PASSWORD_MIN_LENGTH
import ca.pkay.rcloneexplorer.ui.PasswordGeneratorContent
import ca.pkay.rcloneexplorer.ui.PasswordGeneratorDisabledButtons
import ca.pkay.rcloneexplorer.ui.PasswordGeneratorUiState
import ca.pkay.rcloneexplorer.ui.regeneratePassword

class PasswordGeneratorDialog : DialogFragment() {
    interface Callbacks {
        fun onPasswordSelected(
            tag: String?,
            password: String?,
        )
    }

    private var callback: Callbacks? = null
    private var state by mutableStateOf(PasswordGeneratorUiState())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        callback = parentFragment as? Callbacks
        state = restoreState(savedInstanceState)
        return composeDialog {
            PasswordGeneratorContent(
                state = state,
                onStateChange = ::updateState,
                onRefresh = ::regenerate,
            )
            if (state.isValid) {
                DialogButtons(
                    negativeText = getString(R.string.cancel),
                    positiveText = getString(R.string.set_password_button),
                    onNegative = { dismiss() },
                    onPositive = {
                        callback?.onPasswordSelected(tag, state.password)
                        dismiss()
                    },
                )
            } else {
                PasswordGeneratorDisabledButtons(onDismiss = { dismiss() })
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_GENERATED_PASSWORD, state.password)
        outState.putBoolean(SAVED_CHECKBOX_LOWERCASE, state.lowerCase)
        outState.putBoolean(SAVED_CHECKBOX_UPPERCASE, state.upperCase)
        outState.putBoolean(SAVED_CHECKBOX_NUMBERS, state.numbers)
        outState.putBoolean(SAVED_CHECKBOX_SPECIAL_CHARS, state.specialChars)
        outState.putInt(SAVED_PASSWORD_LENGTH, state.length)
    }

    private fun restoreState(saved: Bundle?): PasswordGeneratorUiState =
        if (saved == null) {
            val defaults = PasswordGeneratorUiState()
            defaults.copy(password = regeneratePassword(defaults))
        } else {
            PasswordGeneratorUiState(
                password = saved.getString(SAVED_GENERATED_PASSWORD).orEmpty(),
                length =
                    saved
                        .getInt(SAVED_PASSWORD_LENGTH)
                        .coerceIn(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH),
                lowerCase = saved.getBoolean(SAVED_CHECKBOX_LOWERCASE),
                upperCase = saved.getBoolean(SAVED_CHECKBOX_UPPERCASE),
                numbers = saved.getBoolean(SAVED_CHECKBOX_NUMBERS),
                specialChars = saved.getBoolean(SAVED_CHECKBOX_SPECIAL_CHARS),
            )
        }

    private fun updateState(updated: PasswordGeneratorUiState) {
        if (updated == state) return
        state = updated.copy(password = regeneratePassword(updated))
    }

    private fun regenerate() {
        state = state.copy(password = regeneratePassword(state))
    }

    companion object {
        private const val SAVED_GENERATED_PASSWORD =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.GENERATED_PASSWORD"
        private const val SAVED_PASSWORD_LENGTH =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.PASSWORD_LENGTH"
        private const val SAVED_CHECKBOX_LOWERCASE =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_LOWERCASE"
        private const val SAVED_CHECKBOX_UPPERCASE =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_UPPERCASE"
        private const val SAVED_CHECKBOX_NUMBERS =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_NUMBERS"
        private const val SAVED_CHECKBOX_SPECIAL_CHARS =
            "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_SPECIAL_CHARS"
    }
}
