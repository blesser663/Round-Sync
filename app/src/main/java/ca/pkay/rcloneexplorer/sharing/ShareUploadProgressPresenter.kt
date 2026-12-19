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
    private var activeHandle: ProgressHandle? = null

    override fun obtain(onCancel: () -> Unit): ShareUploadProgress {
        activeHandle?.deactivate()
        val existing = fragmentManager.findFragmentByTag(LOADING_DIALOG_TAG) as? LoadingDialog
        val dialog =
            existing?.apply {
                setOnNegativeListener { onCancel() }
            } ?: LoadingDialog()
                .setTitle(R.string.loading)
                .setNegativeButton(R.string.cancel)
                .setOnNegativeListener { onCancel() }
        val handle = ProgressHandle(dialog)
        activeHandle = handle
        return handle
    }

    override fun dismissActive() {
        activeHandle?.deactivate()
        activeHandle = null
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

    private inner class ProgressHandle(
        private val dialog: DialogFragment,
    ) : ShareUploadProgress {
        private var active = true

        fun deactivate() {
            active = false
        }

        override fun show() {
            if (!active) return
            if (!dialog.isAdded && !fragmentManager.isStateSaved) {
                dialog.show(fragmentManager, LOADING_DIALOG_TAG)
            }
        }

        override fun dismiss() {
            if (!active) return
            active = false
            if (activeHandle === this) activeHandle = null
            dismissDialog(dialog)
        }
    }

    companion object {
        private const val LOADING_DIALOG_TAG = "loading dialog"
    }
}
