package ca.pkay.rcloneexplorer.Fragments

import android.view.View
import androidx.annotation.IdRes
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import jp.wasabeef.recyclerview.animators.LandingAnimator

internal fun View.configureList(@IdRes id: Int) {
    findViewById<RecyclerView>(id).apply {
        layoutManager = LinearLayoutManager(context)
        itemAnimator = LandingAnimator()
    }
}

// Row attachment changes during scrolling. Only data changes affect the empty state.
internal fun RecyclerView.showRows(rows: RecyclerView.Adapter<*>, render: (Int) -> Unit) {
    adapter = rows
    rows.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = render(rows.itemCount)
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = onChanged()
    })
    render(rows.itemCount)
}

internal enum class TriggerScreen { NEEDS_TASK, EMPTY, LIST }

internal fun triggerScreen(hasTasks: Boolean, count: Int) = when {
    !hasTasks -> TriggerScreen.NEEDS_TASK
    count == 0 -> TriggerScreen.EMPTY
    else -> TriggerScreen.LIST
}
