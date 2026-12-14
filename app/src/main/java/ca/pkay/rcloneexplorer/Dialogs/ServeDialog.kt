package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Rclone
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout

class ServeDialog : DialogFragment() {
    fun interface Callback {
        fun onServeOptionsSelected(protocol: Int, allowRemoteAccess: Boolean, user: String, password: String)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val row = dialogView(R.layout.dialog_serve)
        val protocol = row.findViewById<RadioGroup>(R.id.radio_group_protocol)
        val allowRemote = row.findViewById<CheckBox>(R.id.checkbox_allow_remote_access)
        val user = row.findViewById<EditText>(R.id.edit_text_user)
        val password = row.findViewById<EditText>(R.id.edit_text_password)
        val preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val key = getString(R.string.pref_choice_serve_dialog_allow_ext)
        allowRemote.isChecked = preferences.getBoolean(key, false)
        row.findViewById<TextInputLayout>(R.id.text_input_layout_user).hint = getString(R.string.pref_proxy_user)
        row.findViewById<TextInputLayout>(R.id.text_input_layout_password).hint = getString(R.string.pref_proxy_password)
        allowRemote.setOnCheckedChangeListener { button, checked ->
            val message = if (checked) R.string.serve_dialog_remote_notice_enabled
                else R.string.serve_dialog_remote_notice_disabled
            Snackbar.make(button, message, Snackbar.LENGTH_LONG).show()
        }
        return dialogBuilder(row)
            .setTitle(R.string.serve_dialog_title)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val selected = when (protocol.checkedRadioButtonId) {
                    R.id.radio_ftp -> Rclone.SERVE_PROTOCOL_FTP
                    R.id.radio_dlna -> Rclone.SERVE_PROTOCOL_DLNA
                    R.id.radio_webdav -> Rclone.SERVE_PROTOCOL_WEBDAV
                    else -> Rclone.SERVE_PROTOCOL_HTTP
                }
                preferences.edit().putBoolean(key, allowRemote.isChecked).apply()
                host<Callback>().onServeOptionsSelected(
                    selected, allowRemote.isChecked, user.text.toString(), password.text.toString()
                )
            }.create()
    }
}
