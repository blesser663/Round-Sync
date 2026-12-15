package ca.pkay.rcloneexplorer.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout

/**
 * The legacy explorer hides its search row with INVISIBLE. AppCompat measures
 * custom toolbar children before the title, so a hidden full-width row must
 * collapse to leave space for the directory, selection and destination titles.
 */
class ToolbarSearchBar(
    context: Context,
    attrs: AttributeSet?,
) : LinearLayout(context, attrs) {
    override fun setVisibility(visibility: Int) {
        super.setVisibility(if (visibility == INVISIBLE) GONE else visibility)
    }
}
