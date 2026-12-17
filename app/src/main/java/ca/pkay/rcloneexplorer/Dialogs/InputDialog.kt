package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.ClearTextFieldButton

private data class InputDialogConfig(
    val title: String?,
    val message: String?,
    val hint: String?,
    val positive: Int,
    val negative: Int,
    val tag: String?,
    val inputType: Int,
) {
    val isPassword: Boolean
        get() = isPasswordInputType(inputType)

    val keyboardType: KeyboardType
        get() = keyboardTypeForInputType(inputType)
}

class InputDialog : DialogFragment() {
    fun interface OnPositive {
        fun onPositive(
            tag: String?,
            input: String,
        )
    }

    private var inputValue by mutableStateOf(TextFieldValue(""))

    fun setTitle(text: String?) = apply { options.putString("title", text) }

    fun setTitle(id: Int) = apply { options.putInt("titleId", id) }

    fun setMessage(text: String?) = apply { options.putString("message", text) }

    fun setMessage(id: Int) = apply { options.putInt("messageId", id) }

    fun setHint(text: String?) = apply { options.putString("hint", text) }

    fun setHint(id: Int) = apply { options.putInt("hintId", id) }

    fun setPositiveButton(id: Int) = apply { options.putInt("positive", id) }

    fun setNegativeButton(id: Int) = apply { options.putInt("negative", id) }

    fun setFilledText(text: String?) = apply { options.putString("text", text) }

    fun setInputType(type: Int) = apply { options.putInt("type", type) }

    fun setTag(tag: String?) = apply { options.putString("callbackTag", tag) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: Bundle.EMPTY
        val initialText = savedInstanceState?.getString(KEY_INPUT) ?: state.getString("text").orEmpty()
        inputValue =
            TextFieldValue(
                text = initialText,
                selection = TextRange(initialText.length),
            )
        val config = configFrom(state)
        return composeDialog {
            InputDialogContent(
                config = config,
                inputValue = inputValue,
                onInputValueChange = { inputValue = it },
                onDismiss = { dismiss() },
                onPositive = {
                    host<OnPositive>().onPositive(config.tag, inputValue.text)
                    dismiss()
                },
            )
        }
    }

    private fun configFrom(state: Bundle): InputDialogConfig =
        InputDialogConfig(
            title = label(state, "title"),
            message = label(state, "message"),
            hint = label(state, "hint"),
            positive = state.getInt("positive"),
            negative = state.getInt("negative"),
            tag = state.getString("callbackTag"),
            inputType = state.getInt("type"),
        )

    private fun label(
        state: Bundle,
        key: String,
    ): String? = state.getString(key) ?: state.getInt(key + "Id").takeIf { it > 0 }?.let { getString(it) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_INPUT, inputValue.text)
    }

    companion object {
        private const val KEY_INPUT = "agent2_input_text"
    }
}

@Composable
private fun InputDialogContent(
    config: InputDialogConfig,
    inputValue: TextFieldValue,
    onInputValueChange: (TextFieldValue) -> Unit,
    onDismiss: () -> Unit,
    onPositive: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }
    if (config.title != null) DialogTitle(config.title)
    if (config.message != null) {
        Text(
            text = config.message,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val labelContent: @Composable (() -> Unit)? =
        if (config.hint != null) {
            { Text(config.hint) }
        } else {
            null
        }
    val trailingContent: @Composable (() -> Unit)? =
        when {
            config.isPassword -> {
                {
                    PasswordToggleIcon(
                        visible = showPassword,
                        onToggle = { showPassword = !showPassword },
                    )
                }
            }

            inputValue.text.isNotEmpty() -> {
                {
                    ClearTextFieldButton(onClear = { onInputValueChange(TextFieldValue("")) })
                }
            }

            else -> {
                null
            }
        }
    OutlinedTextField(
        value = inputValue,
        onValueChange = onInputValueChange,
        label = labelContent,
        trailingIcon = trailingContent,
        singleLine = true,
        visualTransformation =
            if (config.isPassword && !showPassword) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
        keyboardOptions = KeyboardOptions(keyboardType = config.keyboardType),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
    DialogButtons(
        negativeText = config.negative.takeIf { it > 0 }?.let { stringResource(it) },
        positiveText = config.positive.takeIf { it > 0 }?.let { stringResource(it) },
        onNegative = onDismiss,
        onPositive = onPositive,
    )
}

@Composable
private fun PasswordToggleIcon(
    visible: Boolean,
    onToggle: () -> Unit,
) {
    IconButton(onClick = onToggle) {
        Icon(
            painter =
                painterResource(
                    if (visible) {
                        R.drawable.ic_visibility_off_agent2
                    } else {
                        R.drawable.ic_visibility_agent2
                    },
                ),
            contentDescription =
                stringResource(
                    if (visible) {
                        R.string.agent2_hide_password
                    } else {
                        R.string.agent2_show_password
                    },
                ),
        )
    }
}

private fun keyboardTypeForInputType(inputType: Int): KeyboardType =
    when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> {
            KeyboardType.Number
        }

        InputType.TYPE_CLASS_PHONE -> {
            KeyboardType.Phone
        }

        else -> {
            when (inputType and InputType.TYPE_MASK_VARIATION) {
                InputType.TYPE_TEXT_VARIATION_URI -> KeyboardType.Uri
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS -> KeyboardType.Email
                InputType.TYPE_TEXT_VARIATION_PASSWORD -> KeyboardType.Password
                else -> KeyboardType.Text
            }
        }
    }
