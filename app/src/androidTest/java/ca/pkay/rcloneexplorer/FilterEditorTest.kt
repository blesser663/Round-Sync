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
        val entries =
            mutableListOf(
                FilterEntry(FilterEntry.FILTER_INCLUDE, "*.jpg"),
                FilterEntry(FilterEntry.FILTER_EXCLUDE, "*.tmp"),
            )
        val changes = mutableListOf<Triple<Int, Int, String>>()
        instrumentation.runOnMainSync {
            val parent = FrameLayout(instrumentation.targetContext)
            val adapter =
                FilterEntryRecyclerViewAdapter(
                    entries = entries,
                    onEntryChanged = { index, filterType, filter ->
                        changes += Triple(index, filterType, filter)
                        entries[index] = FilterEntry(filterType, filter)
                    },
                    onRemove = { index -> entries.removeAt(index) },
                )
            val holder = adapter.onCreateViewHolder(parent, 0)
            val text = holder.itemView.findViewById<EditText>(R.id.filter_entry_filter_text)
            adapter.onBindViewHolder(holder, 0)
            adapter.onBindViewHolder(holder, 1)
            text.setText("*.bak")
            adapter.onViewRecycled(holder)
            text.setText("")
        }
        assertEquals(listOf(Triple(1, FilterEntry.FILTER_EXCLUDE, "*.bak")), changes)
        assertEquals("*.jpg", entries[0].filter)
        assertEquals("*.bak", entries[1].filter)
    }
}
