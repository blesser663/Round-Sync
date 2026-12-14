package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R

class LoadingDialog : DialogFragment() {
    fun interface OnNegative {
        fun onNegative()
    }

    private var listener: OnNegative? = null

    fun setTitle(title: String?) = apply { options.putString("title", title) }
    fun setTitle(id: Int) = apply { options.putInt("titleId", id) }
    fun setNegativeButton(text: String?) = apply { options.putString("negative", text) }
    fun setNegativeButton(text: Int) = apply { options.putInt("negativeId", text) }
    fun setCanCancel(cancelable: Boolean) = apply { options.putBoolean("cancelable", cancelable) }
    fun setOnNegativeListener(callback: OnNegative?) = apply { listener = callback }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: Bundle.EMPTY
        isCancelable = state.getBoolean("cancelable")
        val builder = dialogBuilder(dialogView(R.layout.dialog_loading_indicator)).setCancelable(isCancelable)
        val title = state.getString("title")
        val titleId = state.getInt("titleId")
        val negative = state.getString("negative")
        val negativeId = state.getInt("negativeId")
        if (title != null) builder.setTitle(title) else if (titleId > 0) builder.setTitle(titleId)
        if (negative != null) {
            builder.setNegativeButton(negative) { _, _ -> listener?.onNegative() }
        } else if (negativeId > 0) {
            builder.setNeutralButton(negativeId) { _, _ -> listener?.onNegative() }
        }
        return builder.create()
    }
}
