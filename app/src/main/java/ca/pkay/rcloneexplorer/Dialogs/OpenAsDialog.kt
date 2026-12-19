package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard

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
        val listener = host<OnClickListener>()

        @Suppress("DEPRECATION")
        val file = savedInstanceState?.getParcelable<FileItem>(key) ?: arguments?.getParcelable<FileItem>(key)

        fun bind(action: (FileItem) -> Unit) {
            if (file != null) action(file)
            dismiss()
        }

        val options: List<Pair<Int, (FileItem) -> Unit>> =
            listOf(
                R.string.open_as_text to listener::onClickText,
                R.string.open_as_audio to listener::onClickAudio,
                R.string.open_as_video to listener::onClickVideo,
                R.string.open_as_image to listener::onClickImage,
            )

        return composeDialog {
            DialogTitle(stringResource(R.string.open_as))
            RoundSyncCard(modifier = Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, (labelRes, action) ->
                    if (index > 0) DialogCardDivider()
                    DialogActionRow(
                        label = stringResource(labelRes),
                        onClick = { bind(action) },
                    )
                }
            }
        }
    }
}
