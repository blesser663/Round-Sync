package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import android.widget.CheckBox

class GoToDialog : DialogFragment() {
    interface Callbacks {
        fun onRootClicked(isSetAsDefault: Boolean)
        fun onHomeClicked(isSetAsDefault: Boolean)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val row = dialogView(R.layout.dialog_go_to)
        val check = row.findViewById<CheckBox>(R.id.checkbox)
        val listener = host<Callbacks>()
        row.findViewById<View>(R.id.linearLayout_checkbox).setOnClickListener { check.toggle() }
        row.findViewById<View>(R.id.linearLayout_root).setOnClickListener {
            dismiss()
            listener.onRootClicked(check.isChecked)
        }
        row.findViewById<View>(R.id.linearLayout_home).setOnClickListener {
            dismiss()
            listener.onHomeClicked(check.isChecked)
        }
        return dialogBuilder(row).setTitle(R.string.dialog_go_to_title).create()
    }
}
