package ca.pkay.rcloneexplorer.sharing

import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.R

internal interface ShareUploadProgress {
    fun show()

    fun dismiss()
}

internal interface ShareUploadProgressPresenter {
    fun obtain(onCancel: () -> Unit): ShareUploadProgress

    fun dismissActive()
}

internal class FragmentShareUploadProgressPresenter(
    private val fragmentManager: FragmentManager,
) : ShareUploadProgressPresenter {
    override fun obtain(onCancel: () -> Unit): ShareUploadProgress {
        val existing = fragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? LoadingDialog
        val dialog =
            existing?.apply {
                setOnNegativeListener { onCancel() }
            } ?: LoadingDialog()
                .setTitle(R.string.loading)
                .setNegativeButton(R.string.cancel)
                .setOnNegativeListener { onCancel() }
        return object : ShareUploadProgress {
            override fun show() {
                if (!dialog.isAdded && !fragmentManager.isStateSaved) {
                    dialog.show(fragmentManager, LOADING_DIALOG_TAG)
                }
            }

            override fun dismiss() {
                dismissDialog(dialog)
            }
        }
    }

    override fun dismissActive() {
        dismissDialog(fragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? DialogFragment)
    }

    private fun dismissDialog(dialog: DialogFragment?) {
        if (dialog == null) return
        if (dialog.isAdded || dialog.isStateSaved) {
            Dialogs.dismissSilently(dialog)
        } else {
            // DialogFragment.show() commits asynchronously; cancel a pending show when the
            // upload finishes or is cancelled before the fragment attaches.
            dialog.dismissAllowingStateLoss()
        }
    }

    companion object {
        private const val LOADING_DIALOG_TAG = "loading dialog"
    }
}
