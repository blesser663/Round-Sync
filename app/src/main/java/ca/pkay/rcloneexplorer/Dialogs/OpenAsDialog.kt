package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R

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

        return composeDialog {
            OpenAsOption(stringResource(R.string.open_as_text)) {
                bind(listener::onClickText)
            }
            OpenAsOption(stringResource(R.string.open_as_audio)) {
                bind(listener::onClickAudio)
            }
            OpenAsOption(stringResource(R.string.open_as_video)) {
                bind(listener::onClickVideo)
            }
            OpenAsOption(stringResource(R.string.open_as_image)) {
                bind(listener::onClickImage)
            }
        }
    }
}

@Composable
private fun OpenAsOption(
    label: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
