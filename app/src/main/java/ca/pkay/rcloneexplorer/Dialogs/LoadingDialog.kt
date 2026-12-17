package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

    internal fun onNegativeClicked() {
        listener?.onNegative()
        dismiss()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val state = arguments ?: Bundle.EMPTY
        isCancelable = state.getBoolean("cancelable")
        val title =
            state.getString("title")
                ?: state.getInt("titleId").takeIf { it > 0 }?.let { getString(it) }
        val negative =
            state.getString("negative")
                ?: state.getInt("negativeId").takeIf { it > 0 }?.let { getString(it) }

        val dialog =
            composeDialog {
                if (title != null) DialogTitle(title)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = stringResource(R.string.please_wait),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                if (negative != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = ::onNegativeClicked,
                        ) {
                            Text(text = negative)
                        }
                    }
                }
            }
        dialog.setCancelable(isCancelable)
        dialog.setCanceledOnTouchOutside(isCancelable)
        return dialog
    }
}
