package ca.pkay.rcloneexplorer.Dialogs

import android.os.Bundle
import android.view.View
import androidx.annotation.LayoutRes
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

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

internal fun DialogFragment.dialogView(@LayoutRes layout: Int): View =
    requireActivity().layoutInflater.inflate(layout, null)

internal fun DialogFragment.dialogBuilder(view: View) =
    MaterialAlertDialogBuilder(requireContext(), R.style.RoundedCornersDialog).setView(view)

// FragmentManager saves arguments across configuration changes and process recreation.
internal val DialogFragment.options: Bundle
    get() = arguments ?: Bundle().also { arguments = it }

internal inline fun <reified T> DialogFragment.host(): T =
    parentFragment as? T ?: requireActivity() as T
