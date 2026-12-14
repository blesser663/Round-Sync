package ca.pkay.rcloneexplorer

import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FilterEntryRecyclerViewAdapter
import org.junit.Assert.assertEquals
import org.junit.Test

class FilterEditorTest {
    @Test
    fun editsOnlyAffectTheCurrentlyBoundFilter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val first = FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg")
        val second = FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp")
        instrumentation.runOnMainSync {
            val parent = FrameLayout(instrumentation.targetContext)
            val adapter = FilterEntryRecyclerViewAdapter(mutableListOf(first, second))
            val holder = adapter.onCreateViewHolder(parent, 0)
            val text = holder.itemView.findViewById<EditText>(R.id.filter_entry_filter_text)
            adapter.onBindViewHolder(holder, 0)
            adapter.onBindViewHolder(holder, 1)
            text.setText("*.bak")
            adapter.onViewRecycled(holder)
            text.setText("")
        }
        assertEquals("*.jpg", first.filter)
        assertEquals("*.bak", second.filter)
    }
}
