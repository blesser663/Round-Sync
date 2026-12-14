package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.TextView
import android.widget.Toast
import es.dmoral.toasty.Toasty

class LinkDialog : DialogFragment() {
    private val key = "ca.pkay.rcexplorer.LinkDialog.LINK_URL"

    fun setLinkUrl(url: String?) = apply { options.putString(key, url) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val row = dialogView(R.layout.dialog_link)
        val url = savedInstanceState?.getString(key) ?: arguments?.getString(key)
        val label = row.findViewById<TextView>(R.id.text_view)
        label.text = url
        label.setOnClickListener {
            val clipboard = it.context.getSystemService(ClipboardManager::class.java)
            if (clipboard != null && url != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Copied link", url))
                Toasty.info(it.context, getString(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT, true).show()
            }
        }
        return dialogBuilder(row).setPositiveButton(R.string.ok, null).create()
    }
}
