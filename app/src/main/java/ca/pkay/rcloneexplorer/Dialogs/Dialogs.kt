package ca.pkay.rcloneexplorer.Dialogs

import android.os.Bundle
import androidx.fragment.app.DialogFragment

object Dialogs {
    @JvmStatic
    fun dismissSilently(dialog: DialogFragment?) {
        if (dialog == null) return
        when {
            dialog.isStateSaved -> dialog.dismissAllowingStateLoss()
            dialog.isAdded -> dialog.dismiss()
        }
    }
}

// FragmentManager saves arguments across configuration changes and process recreation.
internal val DialogFragment.options: Bundle
    get() = arguments ?: Bundle().also { arguments = it }

internal inline fun <reified T> DialogFragment.host(): T = parentFragment as? T ?: requireActivity() as T
