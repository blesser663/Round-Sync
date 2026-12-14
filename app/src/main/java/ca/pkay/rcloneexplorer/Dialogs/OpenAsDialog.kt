package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Items.FileItem

class OpenAsDialog : DialogFragment() {
    interface OnClickListener {
        fun onClickText(fileItem: FileItem)
        fun onClickAudio(fileItem: FileItem)
        fun onClickVideo(fileItem: FileItem)
        fun onClickImage(fileItem: FileItem)
    }

    private val key = "ca.pkay.rcexplorer.OpenAsDialog.FILE_ITEM"

    fun setFileItem(fileItem: FileItem) = apply { options.putParcelable(key, fileItem) }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val row = dialogView(R.layout.dialog_open_as)
        val listener = host<OnClickListener>()
        @Suppress("DEPRECATION")
        val file = savedInstanceState?.getParcelable<FileItem>(key) ?: arguments?.getParcelable<FileItem>(key)
        fun bind(id: Int, action: (FileItem) -> Unit) {
            row.findViewById<View>(id).setOnClickListener {
                if (file != null) action(file)
                dismiss()
            }
        }
        bind(R.id.open_as_text, listener::onClickText)
        bind(R.id.open_as_audio, listener::onClickAudio)
        bind(R.id.open_as_video, listener::onClickVideo)
        bind(R.id.open_as_image, listener::onClickImage)
        return dialogBuilder(row).create()
    }
}
