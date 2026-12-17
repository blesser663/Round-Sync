package ca.pkay.rcloneexplorer

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.robolectric.shadows.ShadowToast

internal fun latestToastText(): String? {
    val toast = ShadowToast.getLatestToast() ?: return null

    @Suppress("DEPRECATION")
    val root = toast.view
    val texts = mutableListOf<String>()
    if (root != null) {
        collectToastText(root, texts)
    }
    return texts.joinToString(" ").ifBlank { ShadowToast.getTextOfLatestToast() }
}

private fun collectToastText(
    view: View,
    texts: MutableList<String>,
) {
    if (view is TextView) {
        view.text
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let { texts += it }
    }
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) {
            collectToastText(view.getChildAt(index), texts)
        }
    }
}
