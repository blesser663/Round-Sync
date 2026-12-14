package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class InputDialog : DialogFragment() {
    fun interface OnPositive {
        fun onPositive(tag: String?, input: String)
    }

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
        val row = dialogView(R.layout.dialog_input)
        val input = row.findViewById<TextInputEditText>(R.id.dialog_input)
        val builder = dialogBuilder(row)
        fun label(key: String): String? = state.getString(key)
            ?: state.getInt(key + "Id").takeIf { it > 0 }?.let { getString(it) }

        label("title")?.let { builder.setTitle(it) }
        label("message")?.let { builder.setMessage(it) }
        label("hint")?.let { row.findViewById<TextInputLayout>(R.id.dialog_input_layout).hint = it }
        state.getInt("type").takeIf { it > 0 }?.let { input.inputType = it }
        state.getString("text")?.let {
            input.setText(it)
            input.setSelection(input.length())
        }
        val positive = state.getInt("positive")
        val negative = state.getInt("negative")
        if (positive > 0) builder.setPositiveButton(positive) { _, _ ->
            host<OnPositive>().onPositive(state.getString("callbackTag"), input.text.toString())
        }
        if (negative > 0) builder.setNegativeButton(negative, null)
        return builder.create()
    }
}
